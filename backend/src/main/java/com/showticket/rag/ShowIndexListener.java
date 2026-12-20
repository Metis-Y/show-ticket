package com.showticket.rag;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@ConditionalOnProperty(name = "showticket.rag.auto-sync", matchIfMissing = true)
@RequiredArgsConstructor
public class ShowIndexListener implements ApplicationRunner {

    private final ShowIndexService index;
    private final ShowEmbedding embedding;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();

    @Override
    public void run(ApplicationArguments args) {
        if (!embedding.isConfigured()) {
            log.info("未配置向量服务，跳过演出索引同步");
            return;
        }

        // 显式指定同步时，等首次核对结束再返回。正常启动不阻塞后端。
        boolean waitForSync = args.containsOption("sync-show-index");
        if (waitForSync) {
            sync(null);
        }
        // 直接在 MySQL 下架、删除或改条款时没有业务事件，定期核对两份索引。
        worker.scheduleWithFixedDelay(() -> sync(null), waitForSync ? 5 : 0, 5, TimeUnit.MINUTES);
    }

    // 只在事务提交后同步。向量服务异常不会回滚演出或影响售票。
    @TransactionalEventListener
    public void afterCommit(ShowIndexChanged event) {
        if (embedding.isConfigured()) {
            worker.execute(() -> sync(event.showId()));
        }
    }

    private void sync(Long showId) {
        try {
            index.sync(showId);
            log.info("演出索引同步成功，范围={}", showId == null ? "全部" : showId);
        } catch (RuntimeException error) {
            log.warn("演出索引同步失败，showId={}，异常类型={}", showId, error.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void close() {
        worker.shutdown();
    }
}
