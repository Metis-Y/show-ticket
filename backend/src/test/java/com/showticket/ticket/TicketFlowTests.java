package com.showticket.ticket;

import com.showticket.dto.Result;
import com.showticket.dto.UserDTO;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketVerify;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketVerifyMapper;
import com.showticket.mq.TicketMessageProducer;
import com.showticket.service.IShowStockService;
import com.showticket.service.ITicketOrderService;
import com.showticket.service.StockReleaseOutbox;
import com.showticket.support.ContainerIntegrationSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.sql.Statement;
import java.time.LocalDateTime;

import static com.showticket.config.BusinessTime.BEIJING;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static com.showticket.utils.RedisConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 需要已迁移且已初始化种子的 MySQL 测试库和 Redis。使用单独的演出及账号。 */
@SpringBootTest(properties = "app.grab.mode=sync")
class TicketFlowTests extends ContainerIntegrationSupport {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private IShowStockService stock;
    @Autowired private ITicketOrderService orders;
    @Autowired private StockReleaseOutbox outbox;
    @Autowired private TicketService tickets;
    @Autowired private TicketVerificationService verification;
    @MockitoSpyBean private TicketMapper ticketMapper;
    @MockitoSpyBean private TicketVerifyMapper verifyMapper;
    @MockitoSpyBean private TicketMessageProducer producer;

    private Long userId;
    private Long staffId;
    private Long showId;

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        if (showId != null) {
            List<Long> orderIds = jdbc.queryForList("SELECT id FROM tb_ticket_order WHERE show_id = ?", Long.class, showId);
            jdbc.update("DELETE v FROM ticket_verify v JOIN ticket t ON t.id = v.ticket_id WHERE t.show_id = ?", showId);
            jdbc.update("DELETE FROM tb_stock_release_outbox WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM ticket WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_ticket_order WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_show_stock WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_show WHERE id = ?", showId);
            redis.delete(List.of(GRAB_STOCK_KEY + showId, TICKET_ORDER_KEY + showId, SHOW_WINDOW_KEY + showId));
            for (Long orderId : orderIds) {
                redis.delete(COMPENSATE_KEY + orderId);
            }
        }
        if (staffId != null) {
            jdbc.update("DELETE FROM operation_log WHERE user_id = ?", staffId);
            jdbc.update("DELETE FROM tb_user WHERE id = ?", staffId);
        }
        if (userId != null) {
            jdbc.update("DELETE FROM tb_user WHERE id = ?", userId);
        }
    }

    @Test
    void paymentIssuesOneTicketAndExcludesOtherUsers() {
        long orderId = seed(false);
        assertTrue(orders.payOrder(orderId).getSuccess());
        assertTrue(orders.payOrder(orderId).getSuccess());
        assertEquals(1, countTickets());
        Ticket ticket = issuedTicket(orderId);
        assertEquals(4, UUID.fromString(ticket.getCode()).version());
        assertTrue(tickets.detail(userId, ticket.getId()).getSuccess());
        assertFalse(tickets.detail(staffId, ticket.getId()).getSuccess());
    }

    @Test
    void failedIssuanceRollsBackPayment() {
        long orderId = seed(false);
        doReturn(0).when(ticketMapper).insert(any(Ticket.class));
        assertThrows(IllegalStateException.class, () -> orders.payOrder(orderId));
        assertEquals(1, statusOf(orderId));
        assertEquals(0, countTickets());
    }

    @Test
    void parallelSameAndDifferentRequestsCreateOnlyOneVerification() throws Exception {
        long orderId = seed(true);
        Ticket ticket = payAndGet(orderId);
        String request = UUID.randomUUID().toString();
        Callable<Result> original = () -> verification.verify(showId, staffId, ticket.getCode(), request);
        List<Result> sameId = parallel(original, original);
        assertTrue(sameId.stream().allMatch(Result::getSuccess));
        assertEquals(1, sameId.stream().map(result -> (TicketVerificationService.Verification) result.getData())
                .filter(TicketVerificationService.Verification::replayed).count());
        assertEquals("票券已核销",
                verification.verify(showId, staffId, ticket.getCode(), UUID.randomUUID().toString()).getErrorMsg());
        assertEquals("核销请求 ID 冲突", verification.verify(showId, userId, ticket.getCode(), request).getErrorMsg());
        assertEquals(3, statusOf(orderId));
        assertEquals(1, countVerifications(ticket.getId()));
    }

    @Test
    void competingIndependentScansAndRefundCannotBothSucceed() throws Exception {
        long orderId = seed(true);
        Ticket ticket = payAndGet(orderId);
        Callable<Result> scan = () -> verification.verify(showId, staffId, ticket.getCode(), UUID.randomUUID().toString());
        List<Result> outcomes = parallel(scan, scan, () -> refund(ticket));
        assertEquals(1, outcomes.stream().filter(Result::getSuccess).count());
        assertTrue(List.of("已超过退票截止时间", "已核销票券不能退票").contains(outcomes.getLast().getErrorMsg()));
        assertEquals(1, countVerifications(ticket.getId()));
        assertEquals(3, statusOf(orderId));
        assertEquals(9, mysqlStock());
    }

    @Test
    void failedVerificationInsertRollsBackTicketAndOrder() {
        long orderId = seed(true);
        Ticket ticket = payAndGet(orderId);
        doReturn(0).when(verifyMapper).insert(any(TicketVerify.class));
        assertThrows(IllegalStateException.class,
                () -> verification.verify(showId, staffId, ticket.getCode(), UUID.randomUUID().toString()));
        assertEquals("UNUSED", ticketStatus(ticket.getId()));
        assertEquals(2, statusOf(orderId));
        assertEquals(0, countVerifications(ticket.getId()));
    }

    @Test
    void refundRestoresBothStocksOnceAndAllowsAnotherPurchase() {
        long orderId = seed(false);
        Ticket ticket = payAndGet(orderId);
        redis.opsForSet().add(TICKET_ORDER_KEY + showId, userId.toString());
        assertFalse(tickets.refund(staffId, ticket.getId(), null).getSuccess());
        assertTrue(refund(ticket).getSuccess());
        assertFalse(refund(ticket).getSuccess());
        assertEquals(6, statusOf(orderId));
        assertEquals("CANCELLED", ticketStatus(ticket.getId()));
        assertEquals(10, mysqlStock());
        assertEquals("10", redis.opsForValue().get(GRAB_STOCK_KEY + showId));
        assertFalse(Boolean.TRUE.equals(redis.opsForSet().isMember(TICKET_ORDER_KEY + showId, userId.toString())));
        assertEquals(1, countOutbox(orderId, true));
        doNothing().when(producer).sendOrderTimeout(anyLong());
        Result repurchase = orders.grabTicket(showId);
        assertTrue(repurchase.getSuccess(), repurchase.getErrorMsg());
        assertNotEquals(Long.toString(orderId), repurchase.getData());
        assertEquals(9, mysqlStock());
        assertEquals("9", redis.opsForValue().get(GRAB_STOCK_KEY + showId));
    }

    @Test
    void refundSucceedsWhenRedisReleaseFailsAndOutboxRetries() {
        long orderId = seed(false);
        Ticket ticket = payAndGet(orderId);
        String stockKey = GRAB_STOCK_KEY + showId;
        redis.opsForSet().add(TICKET_ORDER_KEY + showId, userId.toString());
        redis.delete(stockKey);
        redis.opsForList().rightPush(stockKey, "invalid stock type");

        assertTrue(refund(ticket).getSuccess());
        assertEquals(6, statusOf(orderId));
        assertEquals(10, mysqlStock());
        assertEquals(1, countOutbox(orderId, false));
        assertFalse(Boolean.TRUE.equals(redis.hasKey(COMPENSATE_KEY + orderId)));

        redis.delete(stockKey);
        redis.opsForValue().set(stockKey, "9");
        jdbc.update("UPDATE tb_stock_release_outbox SET next_attempt_at = CURRENT_TIMESTAMP(3) WHERE order_id = ?", orderId);
        outbox.retryPending();

        assertEquals(1, countOutbox(orderId, true));
        assertEquals("10", redis.opsForValue().get(stockKey));
        assertFalse(Boolean.TRUE.equals(redis.opsForSet().isMember(TICKET_ORDER_KEY + showId, userId.toString())));
    }

    @Test
    void failedMysqlStockRestoreRollsBackRefund() {
        long orderId = seed(false);
        Ticket ticket = payAndGet(orderId);
        jdbc.update("DELETE FROM tb_show_stock WHERE show_id = ?", showId);
        assertThrows(IllegalStateException.class, () -> refund(ticket));
        assertEquals(2, statusOf(orderId));
        assertEquals("UNUSED", ticketStatus(ticket.getId()));
        assertEquals("9", redis.opsForValue().get(GRAB_STOCK_KEY + showId));
        assertEquals(0, countOutbox(orderId, false));
    }

    private Result refund(Ticket ticket) {
        var preview = (TicketService.Preview) tickets.preview(userId, ticket.getId()).getData();
        return tickets.refund(userId, ticket.getId(), preview.confirmationToken());
    }

    @Test
    void validRefundAndVerificationCompeteInOverlappingWindow() throws Exception {
        long id = seed(true);
        var start = LocalDateTime.now(BEIJING).plusMinutes(90);
        jdbc.update("UPDATE tb_show SET start_time=?,pay_value=20000 WHERE id=?", start, showId);
        jdbc.update("UPDATE refund_policy SET deadline_hours=1 WHERE show_id=?", showId);
        jdbc.update("UPDATE refund_tier r JOIN refund_policy p ON p.id=r.policy_id SET r.before_hours=1, r.refund_percent=80 WHERE p.show_id=?", showId);
        var ticket = payAndGet(id);
        var preview = (TicketService.Preview) tickets.preview(userId, ticket.getId()).getData();
        assertEquals(16000L, preview.refundFen());
        var outcomes = parallel(
                () -> verification.verify(showId, staffId, ticket.getCode(), UUID.randomUUID().toString()),
                () -> tickets.refund(userId, ticket.getId(), preview.confirmationToken()));
        assertEquals(1, outcomes.stream().filter(Result::getSuccess).count());
        boolean refunded = outcomes.getLast().getSuccess();
        assertEquals(refunded ? 6 : 3, statusOf(id));
        assertEquals(refunded ? "CANCELLED" : "USED", ticketStatus(ticket.getId()));
        assertEquals(refunded ? 0 : 1, countVerifications(ticket.getId()));
        assertEquals(refunded ? 10 : 9, mysqlStock());
        assertEquals(refunded ? "10" : "9", redis.opsForValue().get(GRAB_STOCK_KEY + showId));
        assertEquals(refunded ? 1 : 0, countOutbox(id, true));
    }

    private long seed(boolean open) {
        userId = user();
        staffId = user();
        long venue = jdbc.queryForObject("SELECT id FROM tb_venue ORDER BY id LIMIT 1", Long.class);
        LocalDateTime now = LocalDateTime.now(BEIJING);
        showId = insert("INSERT INTO tb_show (venue_id, title, start_time, finish_time) VALUES (?, ?, ?, ?)",
                venue, "核销集成测试", now.plusHours(open ? 1 : 4), now.plusHours(6));
        jdbc.update("INSERT INTO tb_show_stock (show_id, stock, begin_time, end_time) VALUES (?, 9, ?, ?)",
                showId, now.minusHours(1), now.plusHours(1));
        long orderId = ThreadLocalRandom.current().nextLong(8_000_000_000_000_000_000L, 8_100_000_000_000_000_000L);
        jdbc.update("INSERT INTO tb_ticket_order (id, user_id, show_id, status, create_time) VALUES (?, ?, ?, 1, ?)",
                orderId, userId, showId, now);
        jdbc.update("INSERT INTO refund_policy(show_id, refund_enabled, deadline_hours) VALUES (?,1,2)", showId);
        jdbc.update("INSERT INTO refund_tier(policy_id,before_hours,refund_percent) SELECT id,2,100 FROM refund_policy WHERE show_id=?", showId);
        stock.warmUp(showId);
        UserDTO principal = new UserDTO();
        principal.setId(userId);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        return orderId;
    }

    private Ticket payAndGet(long orderId) {
        assertTrue(orders.payOrder(orderId).getSuccess());
        return issuedTicket(orderId);
    }

    private Ticket issuedTicket(long orderId) {
        Long id = jdbc.queryForObject("SELECT id FROM ticket WHERE order_id = ?", Long.class, orderId);
        return ticketMapper.selectById(id);
    }

    private int statusOf(long orderId) {
        return jdbc.queryForObject("SELECT status FROM tb_ticket_order WHERE id = ?", Integer.class, orderId);
    }

    private String ticketStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM ticket WHERE id = ?", String.class, id);
    }

    private int countTickets() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ticket WHERE show_id = ?", Integer.class, showId);
    }

    private int countOutbox(long orderId, boolean completed) {
        String completion = completed ? "IS NOT NULL" : "IS NULL";
        return jdbc.queryForObject("SELECT COUNT(*) FROM tb_stock_release_outbox WHERE order_id = ? AND completed_at "
                + completion, Integer.class, orderId);
    }

    private int countVerifications(Long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ticket_verify WHERE ticket_id = ?", Integer.class, id);
    }

    private int mysqlStock() {
        return jdbc.queryForObject("SELECT stock FROM tb_show_stock WHERE show_id = ?", Integer.class, showId);
    }

    private long user() {
        String phone = "137" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
        return insert("INSERT INTO tb_user (phone, nick_name) VALUES (?, 'ticket test')", phone);
    }

    private long insert(String sql, Object... args) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    @SafeVarargs
    private final List<Result> parallel(Callable<Result>... operations) throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var go = new CountDownLatch(1);
            var calls = new java.util.ArrayList<java.util.concurrent.Future<Result>>();
            for (Callable<Result> operation : operations) {
                calls.add(threads.submit(() -> {
                    if (!go.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("并发测试未能同步启动");
                    }
                    return operation.call();
                }));
            }
            go.countDown();
            var results = new java.util.ArrayList<Result>();
            for (var call : calls) {
                results.add(call.get(10, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
