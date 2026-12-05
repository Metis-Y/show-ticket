package com.showticket.service.impl;

import com.showticket.dto.Result;
import com.showticket.mq.TicketMessageProducer;
import com.showticket.mq.TicketOrderMessage;
import com.showticket.service.IWaitlistService;
import com.showticket.utils.RedisIdWorker;
import com.showticket.utils.TicketCompensator;
import com.showticket.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.showticket.utils.RedisConstants.*;

/**
 * 候补购票。
 *
 * <p>排队用 ZSet（score=登记时间，先到先得）；关单释放票时由 {@link #dispatch} 原子地
 * 「弹队首 + 预扣库存与占位 + 写预出票记录」，之后候补者走与普通抢票完全相同的
 * 下单消息 / 幂等落库 / 死信 / 补偿链路。预出票记录由扫表对账兜底（超时无订单则撤销预扣并重新派发）。</p>
 */
@Slf4j
@Service
public class WaitlistServiceImpl implements IWaitlistService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedisIdWorker redisIdWorker;
    @Resource
    private TicketMessageProducer ticketMessageProducer;
    @Resource
    private TicketCompensator ticketCompensator;
    @Resource
    private SimpMessagingTemplate messagingTemplate;

    private static final DefaultRedisScript<Long> JOIN_SCRIPT;
    private static final DefaultRedisScript<String> DISPATCH_SCRIPT;

    static {
        JOIN_SCRIPT = new DefaultRedisScript<>();
        JOIN_SCRIPT.setLocation(new ClassPathResource("waitlist.lua"));
        JOIN_SCRIPT.setResultType(Long.class);

        DISPATCH_SCRIPT = new DefaultRedisScript<>();
        DISPATCH_SCRIPT.setLocation(new ClassPathResource("dispatch.lua"));
        DISPATCH_SCRIPT.setResultType(String.class);
    }

    @Override
    public Result join(Long showId) {
        Long userId = UserHolder.getUser().getId();
        Long result = stringRedisTemplate.execute(
                JOIN_SCRIPT,
                Arrays.asList(WAITLIST_KEY + showId, TICKET_ORDER_KEY + showId),
                userId.toString(),
                String.valueOf(System.currentTimeMillis()),
                String.valueOf(WAITLIST_LIMIT));
        if (result == null) {
            return Result.fail("候补登记失败，请稍后重试");
        }
        if (result == -1L) {
            return Result.fail("您已持有该场演出的票");
        }
        if (result == 0L) {
            return Result.fail("候补人数已满");
        }
        return Result.ok(Map.of("position", result));
    }

    @Override
    public Result cancel(Long showId) {
        Long userId = UserHolder.getUser().getId();
        stringRedisTemplate.opsForZSet().remove(WAITLIST_KEY + showId, userId.toString());
        return Result.ok();
    }

    @Override
    public Result position(Long showId) {
        Long userId = UserHolder.getUser().getId();
        Long rank = stringRedisTemplate.opsForZSet().rank(WAITLIST_KEY + showId, userId.toString());
        return Result.ok(Map.of("position", rank == null ? 0L : rank + 1));
    }

    @Override
    public void dispatch(Long showId) {
        Long orderId = redisIdWorker.nextId("order");
        Long userId;
        try {
            String uid = stringRedisTemplate.execute(
                    DISPATCH_SCRIPT,
                    Arrays.asList(
                            WAITLIST_KEY + showId,
                            GRAB_STOCK_KEY + showId,
                            TICKET_ORDER_KEY + showId,
                            WAIT_BOOK_KEY + orderId,
                            WAIT_BOOKING_KEY),
                    String.valueOf(showId),
                    String.valueOf(WAIT_BOOK_TTL),
                    String.valueOf(System.currentTimeMillis()),
                    orderId.toString());
            if (uid == null || uid.isEmpty()) {
                return;
            }
            userId = Long.valueOf(uid);
        } catch (Exception e) {
            log.error("[候补] 派发脚本执行失败 showId={}", showId, e);
            return;
        }

        // 候选补者发下单消息：与普通抢票同款；发送失败则回补预扣，票回池
        try {
            ticketMessageProducer.sendGrabOrder(new TicketOrderMessage(orderId, userId, showId));
        } catch (Exception e) {
            log.error("[候补] 下单消息发送失败，回补预扣 showId={}, userId={}", showId, userId, e);
            ticketCompensator.compensate(orderId, showId, userId);
            clearBookRecord(orderId);
            return;
        }

        // 与普通抢票一致：写「创建中」标记，发延迟关单消息（失败不回补，扫表兜底）
        stringRedisTemplate.opsForValue()
                .set(ORDER_CREATING_KEY + orderId, "1", ORDER_CREATING_TTL, TimeUnit.SECONDS);
        try {
            ticketMessageProducer.sendOrderTimeout(orderId);
        } catch (Exception e) {
            log.error("[候补] 延迟关单消息发送失败，交由扫表兜底 orderId={}", orderId, e);
        }

        // 通知候补者（orderId 转字符串，避免前端 JS 解析 18 位数字丢精度）
        try {
            messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/waitlist-result",
                    Map.of("showId", showId, "orderId", orderId.toString()));
        } catch (Exception e) {
            log.warn("[候补] WebSocket 通知发送失败 userId={}, orderId={}", userId, orderId, e);
        }
        log.info("[候补] 已派发给候补者 orderId={}, showId={}, userId={}", orderId, showId, userId);
    }

    /** 清理预出票记录（发送失败回补时用；落库成功后的清理由对账任务完成） */
    private void clearBookRecord(Long orderId) {
        stringRedisTemplate.opsForZSet().remove(WAIT_BOOKING_KEY, orderId.toString());
        stringRedisTemplate.delete(WAIT_BOOK_KEY + orderId);
    }
}