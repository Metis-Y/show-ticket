package com.showticket.utils;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.util.Arrays;
import java.util.List;

import static com.showticket.utils.RedisConstants.COMPENSATE_KEY;
import static com.showticket.utils.RedisConstants.COMPENSATE_MARK_TTL;
import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.TICKET_ORDER_KEY;

/**
 * 抢票预扣的幂等回补。
 *
 * <p>把「库存 +1、释放一人一票占位」放进一个 Lua 脚本，同时用 SETNX 按订单号抢「已回补」标记。
 * 整个脚本在 Redis 单线程内原子执行，进程哪怕在回补中途崩溃，也不会留下
 * 「库存加了但占位没删」这个中间态；重启后消息重投，SETNX 抢不到标记就直接跳过，不会重复加库存。</p>
 */
@Slf4j
@Component
public class TicketCompensator {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private static final DefaultRedisScript<Long> COMPENSATE_SCRIPT;

    static {
        COMPENSATE_SCRIPT = new DefaultRedisScript<>();
        COMPENSATE_SCRIPT.setLocation(new ClassPathResource("compensate.lua"));
        COMPENSATE_SCRIPT.setResultType(Long.class);
    }

    /**
     * 回补一次抢票预扣（幂等）。
     *
     * @return true 本次真正执行了回补；false 该订单已回补过，跳过
     */
    public boolean compensate(Long orderId, Long showId, Long userId) {
        return compensate(orderId, showId, userId, "reservation", "");
    }

    public void releaseCommittedOrder(long orderId, long showId, long userId, long deadlineMillis) {
        compensate(orderId, showId, userId, "committed", String.valueOf(deadlineMillis));
    }

    private boolean compensate(Long orderId, Long showId, Long userId, String source, String deadline) {
        List<String> keys = Arrays.asList(
                COMPENSATE_KEY + orderId,
                GRAB_STOCK_KEY + showId,
                TICKET_ORDER_KEY + showId);
        Long result = stringRedisTemplate.execute(
                COMPENSATE_SCRIPT,
                keys,
                String.valueOf(userId),
                String.valueOf(COMPENSATE_MARK_TTL),
                source, deadline);
        if (result == null && !"reservation".equals(source)) {
            throw new IllegalStateException("Redis 库存回补未返回结果");
        }
        if (Long.valueOf(2).equals(result)) {
            log.warn("[补偿] 库存键缺失，已释放购买占位，库存由预热路径从 MySQL 加载 showId={}", showId);
            return true;
        }
        boolean done = Long.valueOf(1).equals(result);
        if (done) {
            log.info("[补偿] 回补 Redis 预扣 orderId={}, showId={}, userId={}", orderId, showId, userId);
        } else {
            log.warn("[补偿] 该订单已回补过，跳过 orderId={}, showId={}", orderId, showId);
        }
        return done;
    }
}
