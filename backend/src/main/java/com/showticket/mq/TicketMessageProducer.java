package com.showticket.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import com.showticket.utils.TicketCompensator;

/**
 * 抢票相关消息的统一出口。
 *
 * 抢票下单消息开启 publisher confirm + return：把「发出去默认成功」变成能感知
 * broker 是否确认收下 / 是否路由成功；nack 或退回时回补 Redis 预扣（库存 + 限购占位），
 * 否则会「扣了票却没订单」。
 * 延迟关单消息不确认：它只是「超时后自动关单」的定时器，丢了由定时扫表兜底，
 * 不需要和抢票消息同等对待。
 */
@Component
@Slf4j
public class TicketMessageProducer {

    @Resource
    private RabbitTemplate rabbitTemplate;
    @Resource
    private TicketCompensator ticketCompensator;

    /**
     * 抢票下单消息的投递凭证。confirm 回调里要靠它拿到 showId/userId 来回补——
     * 此刻订单还没落库，只有 Redis 里的预扣记录，没有订单可查。
     */
    private static class TicketCorrelationData extends CorrelationData {
        private final Long orderId;
        private final Long showId;
        private final Long userId;

        TicketCorrelationData(TicketOrderMessage m) {
            super(String.valueOf(m.getOrderId()));
            this.orderId = m.getOrderId();
            this.showId = m.getShowId();
            this.userId = m.getUserId();
        }
    }

    @PostConstruct
    public void initPublisherConfirm() {
        // 1) broker 确认：nack 说明 broker 根本没收下（连接断 / 交换机不存在 / 被拒），回补 Redis 预扣
        rabbitTemplate.setConfirmCallback((correlationData, ack, cause) -> {
            // 只有抢票下单消息带了凭证；延迟关单消息没带，直接忽略
            if (!(correlationData instanceof TicketCorrelationData cd)) {
                return;
            }
            if (!ack) {
                log.error("[MQ] 抢票消息 broker 未确认，回补 orderId={}, showId={}, userId={}，cause={}",
                        cd.orderId, cd.showId, cd.userId, cause);
                ticketCompensator.compensate(cd.orderId, cd.showId, cd.userId);
            }
            // ack=true 但路由失败的情况由下面 ReturnsCallback 处理（return 消息先于 confirm 到达），
            // 这里不检查 getReturned()，避免和 ReturnsCallback 重复回补
        });

        // 2) 路由失败：mandatory=true 时不可路由的消息会被 broker 退回，在 ReturnsCallback 里回补 Redis 预扣
        rabbitTemplate.setReturnsCallback(returned -> {
            // 只关心抢票下单消息；延迟关单消息不可路由不在这里补偿，交给定时扫表兜底
            if (!RabbitMqConfig.GRAB_ROUTING_KEY.equals(returned.getRoutingKey())) {
                return;
            }
            try {
                TicketOrderMessage m = (TicketOrderMessage) rabbitTemplate.getMessageConverter()
                        .fromMessage(returned.getMessage());
                log.error("[MQ] 抢票消息不可路由被退回，回补 orderId={}, showId={}, userId={}",
                        m.getOrderId(), m.getShowId(), m.getUserId());
                ticketCompensator.compensate(m.getOrderId(), m.getShowId(), m.getUserId());
            } catch (Exception e) {
                log.error("[MQ] 被退回消息反序列化失败，无法回补", e);
            }
        });
    }

    /**
     * 抢票成功后异步下单
     */
    public void sendGrabOrder(TicketOrderMessage message) {
        rabbitTemplate.convertAndSend(
                RabbitMqConfig.TICKET_EXCHANGE, RabbitMqConfig.GRAB_ROUTING_KEY, message,
                new TicketCorrelationData(message));
        log.debug("[MQ] 抢票消息已发送 orderId={}", message.getOrderId());
    }

    /**
     * 投递延迟消息，TTL 到期后转投超时队列
     */
    public void sendOrderTimeout(Long orderId) {
        rabbitTemplate.convertAndSend(
                RabbitMqConfig.TICKET_EXCHANGE, RabbitMqConfig.DELAY_ROUTING_KEY,
                new OrderTimeoutMessage(orderId));
        log.debug("[MQ] 延迟关单消息已发送 orderId={}", orderId);
    }
}
