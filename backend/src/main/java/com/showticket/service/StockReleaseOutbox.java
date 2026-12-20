package com.showticket.service;

import com.showticket.mapper.StockReleaseTaskMapper;
import com.showticket.utils.TicketCompensator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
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
    private final StockReleaseTaskMapper tasks;
    private final ApplicationEventPublisher events;
    private final TicketCompensator compensator;
    private final TransactionTemplate releaseTransaction;

    public StockReleaseOutbox(StockReleaseTaskMapper tasks, ApplicationEventPublisher events,
                              TicketCompensator compensator, PlatformTransactionManager transactionManager) {
        this.tasks = tasks;
        this.events = events;
        this.compensator = compensator;
        releaseTransaction = new TransactionTemplate(transactionManager);
        releaseTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    record StockReleaseRequested(long orderId) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(long orderId, long showId, long userId) {
        if (tasks.insertPending(orderId, showId, userId) != 1) {
            throw new IllegalStateException("库存回补任务写入失败 orderId=" + orderId);
        }
        events.publishEvent(new StockReleaseRequested(orderId));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void releaseAfterCommit(StockReleaseRequested event) {
        tryRelease(event.orderId());
    }

    @Scheduled(fixedDelayString = "${app.order.outbox-poll-ms:5000}")
    public void retryPending() {
        for (Long orderId : tasks.findDueOrderIds()) {
            // 只有成功推迟下一次执行时间的实例才能处理本轮重试。
            if (tasks.claimForRetry(orderId) == 1) {
                tryRelease(orderId);
            }
        }
    }

    private void tryRelease(long orderId) {
        try {
            // 提交后的监听器仍可能绑定已完成的事务资源，另开事务以持久化完成状态。
            releaseTransaction.executeWithoutResult(status -> {
                var stock = tasks.findPending(orderId);
                if (stock == null) {
                    return;
                }
                compensator.releaseCommittedOrder(orderId, stock.showId(), stock.userId(), stock.deadlineMillis());
                tasks.markCompleted(orderId);
            });
        } catch (RuntimeException ex) {
            log.warn("订单库存回补未完成，等待 Outbox 重试 orderId={}", orderId, ex);
        }
    }
}
