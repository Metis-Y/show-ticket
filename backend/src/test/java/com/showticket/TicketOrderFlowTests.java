package com.showticket;

import com.showticket.entity.TicketOrder;
import com.showticket.mq.TicketOrderMessage;
import com.showticket.service.IShowStockService;
import com.showticket.service.ITicketOrderService;
import com.showticket.support.ContainerIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;

import static com.showticket.utils.RedisConstants.COMPENSATE_KEY;
import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.SHOW_WINDOW_KEY;
import static com.showticket.utils.RedisConstants.TICKET_ORDER_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 MQ 消费者背后的订单核心逻辑（直接调用 service，不依赖 broker）：
 * 落库扣库存 -> 重复消息幂等 -> 超时关单回补 -> 重复关单幂等
 */
@SpringBootTest
@Transactional
class TicketOrderFlowTests extends ContainerIntegrationSupport {
    private static final Long ORDER_ID = 9000000000000000001L;

    @Resource
    private ITicketOrderService ticketOrderService;
    @Resource
    private IShowStockService showStockService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private JdbcTemplate jdbc;

    @Test
    void createThenCancelOrder() {
        Long venue = jdbc.queryForObject("SELECT MIN(id) FROM tb_venue", Long.class);
        Long userId = jdbc.queryForObject("SELECT MIN(id) FROM tb_user", Long.class);
        jdbc.update("INSERT INTO tb_show (venue_id, title) VALUES (?, ?)", venue, "关单回归测试");
        Long showId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        int stockBefore = 5;
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO tb_show_stock (show_id, stock, begin_time, end_time) VALUES (?, ?, ?, ?)",
                showId, stockBefore, now.minusHours(1), now.plusHours(1));
        showStockService.warmUp(showId);
        try {
            // 模拟 Lua 预扣：限购占位 + Redis 库存 -1
            stringRedisTemplate.opsForSet().add(TICKET_ORDER_KEY + showId, userId.toString());
            stringRedisTemplate.opsForValue().decrement(GRAB_STOCK_KEY + showId);

            // 1. 消费消息落库
            ticketOrderService.createTicketOrder(new TicketOrderMessage(ORDER_ID, userId, showId));
            TicketOrder created = ticketOrderService.getById(ORDER_ID);
            assertNotNull(created);
            assertEquals(1, created.getStatus().intValue());
            assertEquals(stockBefore - 1, showStockService.getById(showId).getStock().intValue());

            // 2. 重复消费幂等：库存不能重复扣
            ticketOrderService.createTicketOrder(new TicketOrderMessage(ORDER_ID, userId, showId));
            assertEquals(stockBefore - 1, showStockService.getById(showId).getStock().intValue());

            // 3. 超时关单：状态 4，DB/Redis 库存回补，限购占位释放
            assertTrue(ticketOrderService.cancelTimeoutOrder(ORDER_ID));
            assertEquals(4, ticketOrderService.getById(ORDER_ID).getStatus().intValue());
            assertEquals(stockBefore, showStockService.getById(showId).getStock().intValue());
            assertEquals(String.valueOf(stockBefore),
                    stringRedisTemplate.opsForValue().get(GRAB_STOCK_KEY + showId));
            assertFalse(Boolean.TRUE.equals(
                    stringRedisTemplate.opsForSet().isMember(TICKET_ORDER_KEY + showId, userId.toString())));

            // 4. 重复关单幂等：库存不能加第二次
            assertTrue(ticketOrderService.cancelTimeoutOrder(ORDER_ID));
            assertEquals(stockBefore, showStockService.getById(showId).getStock().intValue());
        } finally {
            // 测试事务会回滚 DB，这里只恢复 Redis
            stringRedisTemplate.delete(List.of(TICKET_ORDER_KEY + showId, GRAB_STOCK_KEY + showId,
                    SHOW_WINDOW_KEY + showId, COMPENSATE_KEY + ORDER_ID));
        }
    }
}
