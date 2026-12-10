package com.showticket.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import com.showticket.utils.TicketCompensator;

/**
 * 死信队列兜底消费者。
 *
 * <p>监听 {@code ticket.dead.queue}：消费重试耗尽（3 次）后消息被投到这里。按消息源分流：</p>
 * <ul>
 *   <li><b>抢票下单消息</b>死信：Redis 已预扣、DB 订单没落库，等于「扣了票没订单」，必须回补
 *       Redis 预扣（库存 +1、释放一人一票占位）；</li>
 *   <li><b>关单消息</b>死信：不做补偿，超时关单有 {@code OrderTimeoutSweeper} 扫表兜底，最终仍会关单回补。</li>
 * </ul>
 *
 * <p>死信只做「补偿 + 留痕」，<b>不重投回原队列</b>：消息之所以连续失败 3 次，多半是「真坏消息」，
 * 重投只会再失败、再进死信，形成死循环；重投决策留给人工。</p>
 */
@Slf4j
@Component
public class DeadLetterConsumer {

    @Resource
    private MessageConverter messageConverter;
    @Resource
    private TicketCompensator ticketCompensator;

    @RabbitListener(queues = RabbitMqConfig.DEAD_QUEUE)
    public void onDeadMessage(Message message) {
        Object payload = messageConverter.fromMessage(message);
        if (payload instanceof TicketOrderMessage grab) {
            // 抢票消息死信：回补 Redis 预扣，避免「扣了票没订单」
            ticketCompensator.compensate(grab.getOrderId(), grab.getShowId(), grab.getUserId());
            log.error("[死信] 抢票消息死信，已回补 Redis 预扣 orderId={}, showId={}, userId={}",
                    grab.getOrderId(), grab.getShowId(), grab.getUserId());
        } else {
            // 关单消息死信：交给扫表兜底，这里只记录
            log.warn("[死信] 关单消息死信，交由扫表兜底处理：id={}",
                    message.getMessageProperties().getMessageId());
        }
    }
}
