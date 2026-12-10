package com.showticket.service;

import com.showticket.utils.TicketCompensator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** 关单或退票后，把 MySQL 已恢复的库存同步回 Redis。 */
@Component
@Slf4j
public class StockReleaseOutbox {
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final TicketCompensator compensator;
    private final TransactionTemplate releaseTransaction;

    public StockReleaseOutbox(JdbcTemplate jdbc, ApplicationEventPublisher events,
                              TicketCompensator compensator, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.events = events;
        this.compensator = compensator;
        releaseTransaction = new TransactionTemplate(transactionManager);
        releaseTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    record StockReleaseRequested(long orderId) {}

    private record PendingStock(long showId, long userId, long deadlineMillis) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(long orderId, long showId, long userId) {
        jdbc.update("""
                INSERT INTO tb_stock_release_outbox (order_id, show_id, user_id, next_attempt_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP(3) + INTERVAL 30 SECOND)
                """, orderId, showId, userId);
        events.publishEvent(new StockReleaseRequested(orderId));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void releaseAfterCommit(StockReleaseRequested event) {
        tryRelease(event.orderId());
    }

    @Scheduled(fixedDelayString = "${app.order.outbox-poll-ms:5000}")
    public void retryPending() {
        var due = jdbc.queryForList("""
                SELECT order_id FROM tb_stock_release_outbox
                WHERE completed_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP(3)
                  AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
                ORDER BY next_attempt_at, order_id LIMIT 100
                """, Long.class);
        for (Long orderId : due) {
            // 推进下一次尝试时间，多个实例同时扫描也只会有一个获得本轮处理资格。
            int claimed = jdbc.update("""
                    UPDATE tb_stock_release_outbox
                    SET next_attempt_at = CURRENT_TIMESTAMP(3) + INTERVAL 30 SECOND
                    WHERE order_id = ? AND completed_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP(3)
                      AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
                    """, orderId);
            if (claimed == 1) {
                tryRelease(orderId);
            }
        }
    }

    private void tryRelease(long orderId) {
        try {
            // 提交后的监听器仍可能绑定已完成的事务资源，另开事务以持久化完成状态。
            releaseTransaction.executeWithoutResult(status -> {
                var pending = jdbc.query("""
                        SELECT show_id, user_id, CAST(UNIX_TIMESTAMP(created_at + INTERVAL 1 DAY) * 1000 AS UNSIGNED) AS deadline
                        FROM tb_stock_release_outbox
                        WHERE order_id = ? AND completed_at IS NULL
                          AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
                        """, (rs, rowNum) -> new PendingStock(rs.getLong("show_id"), rs.getLong("user_id"),
                        rs.getLong("deadline")), orderId);
                if (pending.isEmpty()) {
                    return;
                }
                var stock = pending.getFirst();
                compensator.releaseCommittedOrder(orderId, stock.showId(), stock.userId(), stock.deadlineMillis());
                jdbc.update("""
                        UPDATE tb_stock_release_outbox SET completed_at = CURRENT_TIMESTAMP(3)
                        WHERE order_id = ? AND completed_at IS NULL
                        """, orderId);
            });
        } catch (RuntimeException ex) {
            log.warn("订单库存回补未完成，等待 Outbox 重试 orderId={}", orderId, ex);
        }
    }
}
