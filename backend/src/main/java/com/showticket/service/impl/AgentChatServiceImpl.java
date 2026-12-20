package com.showticket.service.impl;

import com.showticket.agent.ChatMemory;
import com.showticket.agent.VenueAgent;
import com.showticket.dto.AgentContext;
import com.showticket.dto.Result;
import com.showticket.entity.AgentTurn;
import com.showticket.service.IAgentChatService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Service
public class AgentChatServiceImpl implements IAgentChatService {

    private static final String LOCK_KEY = "agent:lock:";
    private static final String BUSY = "上一条回复还在处理中，请稍后再试。";
    private static final AtomicLong REQUEST_ID = new AtomicLong();

    @Resource
    private RedissonClient redisson;
    @Resource
    private AgentContextStore contextStore;
    @Resource
    private VenueAgent agent;

    @Value("${showticket.ai.context.max-tokens:128000}")
    private int maxTokens;
    @Value("${showticket.ai.context.compress-percent:80}")
    private int compressPercent;
    @Value("${showticket.ai.context.summary-tokens:4096}")
    private int summaryTokens;

    @Override
    public Flux<VenueAgent.Event> chat(Long userId, String question) {
        RLock lock = redisson.getLock(LOCK_KEY + userId);

        // SSE 会跨线程。为每次订阅分配独立的锁持有者编号，加锁和解锁使用同一个编号。
        return Flux.using(
                () -> tryLock(lock),
                owner -> reply(userId, question, owner),
                owner -> release(lock, owner)
        ).subscribeOn(Schedulers.boundedElastic()).onErrorResume(e -> {
            log.warn("会话处理失败，userId={}，异常类型={}", userId, e.getClass().getSimpleName());
            return error("暂时无法处理会话，请稍后再试。");
        });
    }

    private long tryLock(RLock lock) {
        long owner = REQUEST_ID.decrementAndGet();
        if (lock.tryLockAsync(owner).toCompletableFuture().join()) {
            return owner;
        }
        return 0;
    }

    private void release(RLock lock, long owner) {
        if (owner != 0) {
            lock.unlockAsync(owner);
        }
    }

    private Flux<VenueAgent.Event> reply(Long userId, String question, long owner) {
        if (owner == 0) {
            return error(BUSY);
        }

        AgentContext context = contextStore.load(userId);
        ChatMemory memory = new ChatMemory(context, question, maxTokens, compressPercent, summaryTokens);

        // 收到完整回复才落库。异常和取消不会把半截回答写入下一轮。
        return agent.reply(question, memory, userId)
                .publishOn(Schedulers.boundedElastic())
                .doOnNext(event -> {
                    memory.collect(event);
                    if ("done".equals(event.name())) {
                        AgentTurn turn = memory.finish();
                        contextStore.save(userId, context, turn);
                    }
                });
    }

    private Flux<VenueAgent.Event> error(String message) {
        return Flux.just(new VenueAgent.Event("error", Map.of("message", message)));
    }

    @Override
    public Result history(Long userId) {
        return Result.ok(contextStore.history(userId));
    }

    @Override
    public Result clear(Long userId) {
        RLock lock = redisson.getLock(LOCK_KEY + userId);
        if (!lock.tryLock()) {
            return Result.fail(BUSY);
        }
        try {
            contextStore.clear(userId);
            return Result.ok();
        } finally {
            lock.unlock();
        }
    }
}
