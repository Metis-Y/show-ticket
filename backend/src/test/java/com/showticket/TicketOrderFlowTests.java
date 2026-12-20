package com.showticket;

import com.showticket.entity.TicketOrder;
import com.showticket.mq.TicketOrderMessage;
import com.showticket.service.IShowStockService;
import com.showticket.service.ITicketOrderService;
import com.showticket.service.StockReleaseOutbox;
import com.showticket.support.ContainerIntegrationSupport;
import com.showticket.utils.RedisIdWorker;
import com.showticket.utils.TicketCompensator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;

import static com.showticket.config.BusinessTime.BEIJING;
import java.util.List;

import static com.showticket.utils.RedisConstants.COMPENSATE_KEY;
import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.SHOW_WINDOW_KEY;
import static com.showticket.utils.RedisConstants.TICKET_ORDER_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证订单落库、超时关单事务及提交后的 Redis 库存回补。
 */
@SpringBootTest
class TicketOrderFlowTests extends ContainerIntegrationSupport {
    private static final int STOCK_BEFORE = 5;

    @Resource
    private ITicketOrderService ticketOrderService;
    @Resource
    private IShowStockService showStockService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private JdbcTemplate jdbc;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private StockReleaseOutbox outbox;
    @Resource
    private TicketCompensator compensator;

    @Resource
    private RedisIdWorker orderIds;

    private Long orderId;
    private Long showId;
    private Long userId;

    @BeforeEach
    void createShowWithReservation() {
        Long venue = jdbc.queryForObject("SELECT MIN(id) FROM tb_venue", Long.class);
        userId = jdbc.queryForObject("SELECT MIN(id) FROM tb_user", Long.class);
        LocalDateTime now = LocalDateTime.now(BEIJING);
        showId = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.update("INSERT INTO tb_show (venue_id, title, start_time, finish_time) VALUES (?, ?, ?, ?)",
                    venue, "关单回归测试", now.plusHours(4), now.plusHours(6));
            Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            jdbc.update("INSERT INTO tb_show_stock (show_id, stock, begin_time, end_time) VALUES (?, ?, ?, ?)",
                    id, STOCK_BEFORE, now.minusHours(1), now.plusHours(1));
            jdbc.update("INSERT INTO refund_policy(show_id, refund_enabled) VALUES (?,0)", id);
            return id;
        });
        orderId = orderIds.nextId("order");
        showStockService.warmUp(showId);
        stringRedisTemplate.opsForSet().add(TICKET_ORDER_KEY + showId, userId.toString());
        stringRedisTemplate.opsForValue().decrement(GRAB_STOCK_KEY + showId);
        ticketOrderService.createTicketOrder(new TicketOrderMessage(orderId, userId, showId));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM tb_stock_release_outbox WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM tb_ticket_order WHERE id = ?", orderId);
        if (showId != null) {
            jdbc.update("DELETE FROM tb_show_stock WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_show WHERE id = ?", showId);
            stringRedisTemplate.delete(List.of(TICKET_ORDER_KEY + showId, GRAB_STOCK_KEY + showId,
                    SHOW_WINDOW_KEY + showId, COMPENSATE_KEY + orderId));
        }
    }

    @Test
    void createThenCancelOrder() {
        TicketOrder created = ticketOrderService.getById(orderId);
        assertNotNull(created);
        assertEquals(1, created.getStatus().intValue());
        assertEquals(STOCK_BEFORE - 1, showStockService.getById(showId).getStock().intValue());

        ticketOrderService.createTicketOrder(new TicketOrderMessage(orderId, userId, showId));
        assertEquals(STOCK_BEFORE - 1, showStockService.getById(showId).getStock().intValue());

        assertTrue(ticketOrderService.cancelTimeoutOrder(orderId));
        assertTrue(ticketOrderService.cancelTimeoutOrder(orderId));
        assertEquals(4, ticketOrderService.getById(orderId).getStatus().intValue());
        assertEquals(STOCK_BEFORE, showStockService.getById(showId).getStock().intValue());
        assertEquals(1, outboxCount());
        assertRedisReleased();
    }

    @Test
    void rollbackAlsoRemovesOutboxAndSkipsRedis() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertTrue(ticketOrderService.cancelTimeoutOrder(orderId));
            assertEquals(1, outboxCount());
            assertEquals(String.valueOf(STOCK_BEFORE - 1), stringRedisTemplate.opsForValue().get(GRAB_STOCK_KEY + showId));
            status.setRollbackOnly();
        });

        assertEquals(0, outboxCount());
        assertEquals(1, ticketOrderService.getById(orderId).getStatus().intValue());
        assertEquals(STOCK_BEFORE - 1, showStockService.getById(showId).getStock().intValue());
        assertEquals(String.valueOf(STOCK_BEFORE - 1), stringRedisTemplate.opsForValue().get(GRAB_STOCK_KEY + showId));
        assertNull(stringRedisTemplate.opsForValue().get(COMPENSATE_KEY + orderId));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retriesPendingOutbox(boolean redisAlreadyReleased) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("UPDATE tb_ticket_order SET status = 4 WHERE id = ?", orderId);
            jdbc.update("UPDATE tb_show_stock SET stock = stock + 1 WHERE show_id = ?", showId);
            jdbc.update("""
                    INSERT INTO tb_stock_release_outbox (order_id, show_id, user_id, next_attempt_at)
                    VALUES (?, ?, ?, CURRENT_TIMESTAMP(3) + INTERVAL 1 DAY)
                    """, orderId, showId, userId);
        });
        if (redisAlreadyReleased) {
            // 模拟 Lua 执行成功、写完成状态前进程退出。
            compensator.releaseCommittedOrder(orderId, showId, userId, System.currentTimeMillis() + 60_000);
        }
        jdbc.update("UPDATE tb_stock_release_outbox SET next_attempt_at = CURRENT_TIMESTAMP(3) WHERE order_id = ?", orderId);

        outbox.retryPending();

        assertRedisReleased();
    }

    private Integer outboxCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tb_stock_release_outbox WHERE order_id = ?", Integer.class, orderId);
    }

    private void assertRedisReleased() {
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM tb_stock_release_outbox WHERE order_id = ? AND completed_at IS NOT NULL
                """, Integer.class, orderId));
        assertEquals(String.valueOf(STOCK_BEFORE), stringRedisTemplate.opsForValue().get(GRAB_STOCK_KEY + showId));
        assertFalse(Boolean.TRUE.equals(
                stringRedisTemplate.opsForSet().isMember(TICKET_ORDER_KEY + showId, userId.toString())));
    }
}
