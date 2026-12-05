package com.showticket.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.entity.TicketOrder;
import com.showticket.service.ITicketOrderService;
import com.showticket.service.IWaitlistService;
import com.showticket.service.impl.TicketOrderServiceImpl;
import com.showticket.utils.TicketCompensator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.showticket.utils.RedisConstants.WAIT_BOOKING_KEY;
import static com.showticket.utils.RedisConstants.WAIT_BOOK_KEY;
import static com.showticket.utils.RedisConstants.WAIT_BOOK_TIMEOUT_MS;

/**
 * 超时关单的扫表兜底。
 *
 * <p>正常路径靠「延迟队列 + 超时队列」的延迟消息及时关单；但延迟消息一旦丢失（broker 重启、
 * 路由错、消费失败耗尽进死信队列），订单会一直挂「未支付」、票被锁死。这里定时扫
 * 「未支付且已超过超时时间」的订单，复用 {@code cancelTimeoutOrder} 补齐最终保证。</p>
 *
 * <p>复用关单的条件更新（status 1→4）自带幂等：和延迟消息并发关同一单时，只有一次
 * 更新成功、只回补一次库存，所以扫表和延迟消息并存互不冲突。</p>
 */
@Slf4j
@Component
public class OrderTimeoutSweeper {

    @Resource
    private ITicketOrderService ticketOrderService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private TicketCompensator ticketCompensator;
    @Resource
    private IWaitlistService waitlistService;

    @Value("${app.order.timeout-ms:300000}")
    private long timeoutMs;

    /** 每 30 秒扫一次；兜底晚于延迟消息，最坏晚约 30 秒完成关单 */
    @Scheduled(fixedDelay = 30_000)
    public void sweepTimeoutOrders() {
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(timeoutMs / 1000);
        List<TicketOrder> expired = ticketOrderService.list(
                Wrappers.<TicketOrder>lambdaQuery()
                        .eq(TicketOrder::getStatus, TicketOrderServiceImpl.STATUS_UNPAID)
                        .lt(TicketOrder::getCreateTime, deadline));
        if (expired.isEmpty()) {
            return;
        }
        for (TicketOrder order : expired) {
            try {
                ticketOrderService.cancelTimeoutOrder(order.getId());
            } catch (Exception e) {
                // 单笔失败不拖垮整轮扫描，下一轮再补
                log.warn("[关单] 扫表兜底处理异常 orderId={}：{}", order.getId(), e.getMessage());
            }
        }
        log.info("[关单] 扫表兜底扫到 {} 笔超时未支付订单", expired.size());
    }

    /**
     * 候补预出票对账：派发时写了「预出票记录」，但订单迟迟没落库（消息丢失 / 消费死信 / 进程崩溃），
     * 超过阈值就撤销预扣（库存 +1、释放占位）并重新尝试派发给下一个候补者。
     */
    @Scheduled(fixedDelay = 30_000)
    public void sweepWaitlistDispatch() {
        long deadline = System.currentTimeMillis() - WAIT_BOOK_TIMEOUT_MS;
        Set<String> staleOrderIds = stringRedisTemplate.opsForZSet()
                .rangeByScore(WAIT_BOOKING_KEY, 0, deadline);
        if (staleOrderIds == null || staleOrderIds.isEmpty()) {
            return;
        }
        for (String orderIdStr : staleOrderIds) {
            try {
                Long orderId = Long.valueOf(orderIdStr);
                String recordKey = WAIT_BOOK_KEY + orderIdStr;
                // 订单已落库：记录过期清理即可
                if (ticketOrderService.getById(orderId) != null) {
                    stringRedisTemplate.opsForZSet().remove(WAIT_BOOKING_KEY, orderIdStr);
                    stringRedisTemplate.delete(recordKey);
                    continue;
                }
                Map<Object, Object> record = stringRedisTemplate.opsForHash().entries(recordKey);
                stringRedisTemplate.opsForZSet().remove(WAIT_BOOKING_KEY, orderIdStr);
                stringRedisTemplate.delete(recordKey);
                if (record.isEmpty()) {
                    continue;
                }
                Long userId = Long.valueOf(record.get("userId").toString());
                Long showId = Long.valueOf(record.get("showId").toString());
                // 预扣了却没落库：撤销预扣，票回池后重新派发给队首
                ticketCompensator.compensate(orderId, showId, userId);
                waitlistService.dispatch(showId);
                log.warn("[候补] 派发超时未落库，已撤销预扣并重新派发 orderId={}, showId={}, userId={}",
                        orderId, showId, userId);
            } catch (Exception e) {
                log.warn("[候补] 对账处理异常 orderId={}：{}", orderIdStr, e.getMessage());
            }
        }
    }
}