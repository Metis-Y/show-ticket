package com.showticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.entity.Show;
import com.showticket.entity.ShowStock;
import com.showticket.mapper.ShowMapper;
import com.showticket.mq.TicketOrderMessage;
import com.showticket.service.IShowStockService;
import com.showticket.service.impl.UserRegistrationService;
import com.showticket.support.ContainerIntegrationSupport;
import com.showticket.utils.JwtUtil;
import com.showticket.utils.RedisIdWorker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.LocalDateTime;

import static com.showticket.config.BusinessTime.BEIJING;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static com.showticket.mq.RabbitMqConfig.DELAY_QUEUE;
import static com.showticket.mq.RabbitMqConfig.GRAB_ROUTING_KEY;
import static com.showticket.mq.RabbitMqConfig.TICKET_EXCHANGE;
import static com.showticket.utils.RedisConstants.COMPENSATE_KEY;
import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.ORDER_CREATING_KEY;
import static com.showticket.utils.RedisConstants.SHOW_WINDOW_KEY;
import static com.showticket.utils.RedisConstants.TICKET_ORDER_KEY;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TicketIntegrationTests.WithoutRateLimit.class)
class TicketIntegrationTests extends ContainerIntegrationSupport {
    private static final Duration MESSAGE_TIMEOUT = Duration.ofSeconds(15);
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(1);

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private RabbitTemplate rabbit;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private IShowStockService stocks;
    @Autowired private ShowMapper shows;
    @Autowired private UserRegistrationService users;
    @Autowired private JwtUtil jwt;
    @Autowired private RedisIdWorker orderIds;

    private final List<Long> fixtureUsers = new ArrayList<>();
    private final Set<Long> submittedOrders = ConcurrentHashMap.newKeySet();
    private Long showId;

    @Test
    void differentUsersCannotOversell() throws Exception {
        show(3, false);
        var buyers = new ArrayList<Actor>();
        for (int i = 0; i < 8; i++) {
            buyers.add(user());
        }
        var results = race(buyers.size(), i -> () -> grab(buyers.get(i)));
        assertEquals(3, results.stream().filter(this::successful).count());
        assertEquals(5, results.stream().filter(result -> error(result).equals("票已售罄")).count());

        await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
            assertEquals(3, orderCount());
            assertEquals(3, number("SELECT COUNT(DISTINCT user_id) FROM tb_ticket_order WHERE show_id = ?", showId));
            assertStock(0);
            assertEquals(3L, redis.opsForSet().size(TICKET_ORDER_KEY + showId));
        });
    }

    @Test
    void oneUserCannotPlaceMultipleConcurrentOrders() throws Exception {
        show(5, false);
        Actor buyer = user();
        var results = race(6, i -> () -> grab(buyer));
        assertEquals(1, results.stream().filter(this::successful).count());
        assertEquals(5, results.stream().filter(result -> error(result).equals("每人限购一张，请勿重复下单")).count());

        await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
            assertEquals(1, orderCount());
            assertStock(4);
            assertEquals(1L, redis.opsForSet().size(TICKET_ORDER_KEY + showId));
        });
        // 用另一主键尝试插入同一用户的有效订单，检查 MySQL 的独立兜底约束。
        Long duplicateId = orderIds.nextId("order");
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
                INSERT INTO tb_ticket_order (id, user_id, show_id, status, create_time)
                VALUES (?, ?, ?, 1, ?)
                """, duplicateId, buyer.id(), showId, LocalDateTime.now(BEIJING)));
        assertEquals(1, orderCount());
    }

    @Test
    void repeatedRabbitDeliveryDoesNotCreateAnotherOrder() throws Exception {
        show(5, false);
        Actor buyer = user();
        long originalId = bookedOrder(buyer);
        Actor nextBuyer = user();
        long nextId = orderIds.nextId("order");
        // 同一发布通道发送重复消息和一笔正常订单，后者落库表明单消费者已处理前一条。
        redis.opsForValue().decrement(GRAB_STOCK_KEY + showId);
        redis.opsForSet().add(TICKET_ORDER_KEY + showId, Long.toString(nextBuyer.id()));
        submittedOrders.add(nextId);
        rabbit.invoke(operations -> {
            operations.convertAndSend(TICKET_EXCHANGE, GRAB_ROUTING_KEY,
                    new TicketOrderMessage(originalId, buyer.id(), showId));
            operations.convertAndSend(TICKET_EXCHANGE, GRAB_ROUTING_KEY,
                    new TicketOrderMessage(nextId, nextBuyer.id(), showId));
            return null;
        });

        await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
            assertEquals(1, number("SELECT COUNT(*) FROM tb_ticket_order WHERE id = ?", nextId));
            assertEquals(1, number("SELECT COUNT(*) FROM tb_ticket_order WHERE user_id = ? AND show_id = ?",
                    buyer.id(), showId));
            assertEquals(2, orderCount());
            assertStock(3);
            assertEquals(2L, redis.opsForSet().size(TICKET_ORDER_KEY + showId));
        });
    }

    @Test
    void failedDatabaseStockDeductionRestoresRedisReservation() throws Exception {
        show(1, false);
        Actor buyer = user();
        // Redis 仍有 1 张可预扣，数据库已售罄，触发真实消费者的库存不足分支。
        jdbc.update("UPDATE tb_show_stock SET stock = 0 WHERE show_id = ?", showId);
        JsonNode accepted = grab(buyer);
        assertTrue(successful(accepted), () -> error(accepted));
        long id = accepted.path("data").asLong();

        await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
            assertEquals(0, orderCount());
            assertEquals(0, mysqlStock());
            assertEquals("1", redis.opsForValue().get(GRAB_STOCK_KEY + showId));
            assertFalse(redis.opsForSet().isMember(TICKET_ORDER_KEY + showId, Long.toString(buyer.id())));
            assertTrue(redis.hasKey(COMPENSATE_KEY + id));
        });
    }

    @Test
    void soldOutRequestIsRejectedWithoutNegativeStock() throws Exception {
        show(0, false);
        Actor buyer = user();
        assertEquals("票已售罄", error(grab(buyer)));
        assertEquals(0, orderCount());
        assertStock(0);
        assertEquals(0L, redis.opsForSet().size(TICKET_ORDER_KEY + showId));
    }

    @Test
    void freeTicketNeedsOwnerPreviewAndReleasesOnlyOnce() throws Exception {
        show(2, false);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        var preview = send(get("/tickets/{id}/refund-preview", ticket.id()), buyer);
        assertTrue(preview.at("/data/allowed").asBoolean());
        assertEquals(0, preview.at("/data/refundFen").asLong(-1));
        assertFalse(successful(send(get("/tickets/{id}/refund-preview", ticket.id()), user())));
        assertFalse(successful(send(post("/tickets/{id}/refund", ticket.id()), buyer)));
        assertEquals(2, orderStatus(ticket));
        var payload = json.writeValueAsBytes(Map.of("confirmationToken", preview.at("/data/confirmationToken").asText()));
        var outcomes = race(2, i -> () -> send(post("/tickets/{id}/refund", ticket.id())
                .contentType(MediaType.APPLICATION_JSON).content(payload), buyer));
        assertEquals(1, outcomes.stream().filter(this::successful).count());
        assertEquals(0L, jdbc.queryForObject("SELECT refund_amount FROM tb_ticket_order WHERE id=?", Long.class, ticket.orderId()));
        assertRefunded(buyer, ticket);
    }

    @Test
    void refundCancelsTicketAndRestoresStock() throws Exception {
        show(2, false);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        assertTrue(successful(refund(buyer, ticket)));
        assertRefunded(buyer, ticket);
    }

    @Test
    void secondRefundCannotRestoreStockAgain() throws Exception {
        show(2, false);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        assertTrue(successful(refund(buyer, ticket)));
        assertEquals("该票已退票", error(refund(buyer, ticket)));
        assertRefunded(buyer, ticket);
    }

    @Test
    void refundIsRejectedAfterShowDeadline() throws Exception {
        show(2, true);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        assertEquals("已超过退票截止时间", error(refund(buyer, ticket)));
        assertEquals(2, orderStatus(ticket));
        assertEquals("UNUSED", ticketStatus(ticket));
        assertStock(1);
        assertTrue(redis.opsForSet().isMember(TICKET_ORDER_KEY + showId, Long.toString(buyer.id())));
    }

    @Test
    void payingAnOrderCreatesExactlyOneElectronicTicket() throws Exception {
        show(2, false);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        assertTrue(successful(send(post("/ticket-order/pay/{id}", ticket.orderId()), buyer)));
        assertEquals(1, number("SELECT COUNT(*) FROM ticket WHERE order_id = ? AND user_id = ? AND show_id = ?",
                ticket.orderId(), buyer.id(), showId));
        assertEquals(4, UUID.fromString(ticket.code()).version());
        assertEquals(2, orderStatus(ticket));
        assertEquals("UNUSED", ticketStatus(ticket));
        assertStock(1);
    }

    @Test
    void concurrentScansCanVerifyOnlyOnce() throws Exception {
        show(2, true);
        Actor staff = staff();
        var ticket = paidTicket(user());
        var results = race(4, i -> () -> verify(staff, ticket, UUID.randomUUID().toString()));
        assertEquals(1, results.stream().filter(this::successful).count());
        assertEquals(3, results.stream().filter(result -> error(result).equals("票券已核销")).count());
        assertVerified(staff, ticket);
    }

    @Test
    void retryingRequestIdReturnsOriginalVerification() throws Exception {
        show(2, true);
        Actor staff = staff();
        var ticket = paidTicket(user());
        String requestId = UUID.randomUUID().toString();
        JsonNode original = verify(staff, ticket, requestId);
        JsonNode retry = verify(staff, ticket, requestId);
        assertTrue(successful(original));
        assertTrue(successful(retry));
        assertFalse(original.at("/data/replayed").asBoolean());
        assertTrue(retry.at("/data/replayed").asBoolean());
        assertEquals(original.at("/data/verifiedAt").asText(), retry.at("/data/verifiedAt").asText());
        assertEquals(1, number("SELECT COUNT(*) FROM ticket_verify WHERE request_id = ?", requestId));
        assertVerified(staff, ticket);
    }

    @Test
    void cancelledTicketCannotBeVerified() throws Exception {
        show(2, false);
        Actor buyer = user();
        Actor staff = staff();
        var ticket = paidTicket(buyer);
        assertTrue(successful(refund(buyer, ticket)));
        // 退票后切换到开放时段，确保拒绝原因是票已作废。
        jdbc.update("UPDATE tb_show SET start_time = ? WHERE id = ?", LocalDateTime.now(BEIJING).plusHours(1), showId);

        assertEquals("票券已作废", error(verify(staff, ticket, UUID.randomUUID().toString())));
        assertEquals(0, verificationCount(ticket));
        assertRefunded(buyer, ticket);
    }

    @Test
    void regularUserReceivesForbiddenForVerification() throws Exception {
        show(2, true);
        Actor buyer = user();
        var ticket = paidTicket(buyer);
        mvc.perform(verificationRequest(ticket, UUID.randomUUID().toString()).header(AUTHORIZATION, buyer.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
        assertEquals("UNUSED", ticketStatus(ticket));
        assertEquals(0, verificationCount(ticket));
        assertStock(1);
    }

    @Test
    void userCannotReadAnotherUsersOrder() throws Exception {
        show(2, false);
        Actor buyer = user();
        Actor stranger = user();
        long id = bookedOrder(buyer);
        assertTrue(successful(send(get("/ticket-order/{id}", id), buyer)));
        JsonNode denied = send(get("/ticket-order/{id}", id), stranger);
        assertFalse(successful(denied));
        assertEquals("订单不存在", error(denied));
        assertFalse(denied.hasNonNull("data"));
        assertEquals(1, orderCount());
        assertStock(1);
    }

    @Test
    void unauthenticatedRequestReceivesUnauthorized() throws Exception {
        show(2, false);
        mvc.perform(post("/ticket-order/grab/{id}", showId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
        assertEquals(0, orderCount());
        assertStock(2);
    }

    @AfterEach
    void cleanFixtures() {
        if (showId != null) {
            if (!submittedOrders.isEmpty()) {
                // 等落库或 Redis 补偿完成。超时则保留当前夹具，由测试容器整体回收。
                await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
                    for (Long id : submittedOrders) {
                        assertTrue(number("SELECT COUNT(*) FROM tb_ticket_order WHERE id = ?", id) == 1
                                || redis.hasKey(COMPENSATE_KEY + id), () -> "抢票消息尚未结束：" + id);
                    }
                });
                amqpAdmin.purgeQueue(DELAY_QUEUE, false);
            }
            jdbc.update("DELETE v FROM ticket_verify v JOIN ticket t ON v.ticket_id = t.id WHERE t.show_id = ?", showId);
            jdbc.update("DELETE FROM tb_stock_release_outbox WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM ticket WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_ticket_order WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_show_stock WHERE show_id = ?", showId);
            jdbc.update("DELETE FROM tb_show WHERE id = ?", showId);
            redis.delete(List.of(GRAB_STOCK_KEY + showId, TICKET_ORDER_KEY + showId, SHOW_WINDOW_KEY + showId));
            for (Long id : submittedOrders) {
                redis.delete(List.of(ORDER_CREATING_KEY + id, COMPENSATE_KEY + id));
            }
        }
        for (Long id : fixtureUsers) {
            jdbc.update("DELETE FROM operation_log WHERE user_id = ?", id);
            jdbc.update("DELETE FROM tb_user WHERE id = ?", id);
            redis.delete("auth:permissions:" + id);
        }
    }

    private void show(int stock, boolean verificationOpen) {
        Long venue = jdbc.queryForObject("SELECT MIN(id) FROM tb_venue", Long.class);
        LocalDateTime now = LocalDateTime.now(BEIJING);
        Show fixture = new Show().setVenueId(venue).setTitle("抢票集成测试")
                .setStartTime(now.plusHours(verificationOpen ? 1 : 4)).setFinishTime(now.plusHours(6));
        assertEquals(1, shows.insert(fixture));
        showId = fixture.getId();
        assertTrue(stocks.save(new ShowStock().setShowId(showId).setStock(stock)
                .setBeginTime(now.minusHours(1)).setEndTime(now.plusHours(1))));
        jdbc.update("INSERT INTO refund_policy(show_id, refund_enabled, deadline_hours) VALUES (?,1,2)", showId);
        jdbc.update("INSERT INTO refund_tier(policy_id,before_hours,refund_percent) SELECT id,2,100 FROM refund_policy WHERE show_id=?", showId);
        stocks.warmUp(showId);
    }

    private Actor user() {
        var account = users.register("13896%06d".formatted(PHONE_SUFFIX.getAndIncrement()));
        fixtureUsers.add(account.getId());
        return new Actor(account.getId(), jwt.issueAccess(account.getId(), account.getNickName(), null));
    }

    private Actor staff() {
        Actor staff = user();
        assertEquals(1, jdbc.update("""
                INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM `role` WHERE code = 'STAFF'
                """, staff.id()));
        return staff;
    }

    private JsonNode grab(Actor buyer) throws Exception {
        JsonNode result = send(post("/ticket-order/grab/{id}", showId), buyer);
        if (successful(result)) {
            long orderId = result.path("data").asLong();
            assertTrue(orderId > 0);
            submittedOrders.add(orderId);
        }
        return result;
    }

    private long bookedOrder(Actor buyer) throws Exception {
        JsonNode result = grab(buyer);
        assertTrue(successful(result), () -> error(result));
        long id = result.path("data").asLong();
        await().atMost(MESSAGE_TIMEOUT).untilAsserted(() -> {
            assertEquals(1, number("SELECT COUNT(*) FROM tb_ticket_order WHERE id = ? AND status = 1", id));
        });
        return id;
    }

    private TicketRef paidTicket(Actor buyer) throws Exception {
        long orderId = bookedOrder(buyer);
        JsonNode result = send(post("/ticket-order/pay/{id}", orderId), buyer);
        assertTrue(successful(result), () -> error(result));
        return jdbc.queryForObject("SELECT id, code FROM ticket WHERE order_id = ?",
                (row, index) -> new TicketRef(row.getLong("id"), orderId, row.getString("code")), orderId);
    }

    private JsonNode verify(Actor staff, TicketRef ticket, String requestId) throws Exception {
        return send(verificationRequest(ticket, requestId), staff);
    }

    private MockHttpServletRequestBuilder verificationRequest(TicketRef ticket, String requestId) throws Exception {
        return post("/staff/ticket-verifications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("showId", showId, "code", ticket.code(), "requestId", requestId)));
    }

    private JsonNode refund(Actor buyer, TicketRef ticket) throws Exception {
        JsonNode preview = send(get("/tickets/{id}/refund-preview", ticket.id()), buyer);
        return send(post("/tickets/{id}/refund", ticket.id()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("confirmationToken",
                        preview.at("/data/confirmationToken").asText("")))), buyer);
    }

    private JsonNode send(MockHttpServletRequestBuilder request, Actor user) throws Exception {
        return json.readTree(mvc.perform(request.header(AUTHORIZATION, user.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private void assertRefunded(Actor buyer, TicketRef ticket) {
        assertEquals(6, orderStatus(ticket));
        assertEquals("CANCELLED", ticketStatus(ticket));
        assertStock(2);
        assertFalse(redis.opsForSet().isMember(TICKET_ORDER_KEY + showId, Long.toString(buyer.id())));
    }

    private void assertVerified(Actor staff, TicketRef ticket) {
        assertEquals(3, orderStatus(ticket));
        assertEquals("USED", ticketStatus(ticket));
        assertEquals(1, verificationCount(ticket));
        assertEquals(staff.id(), jdbc.queryForObject("SELECT staff_id FROM ticket_verify WHERE ticket_id = ?",
                Long.class, ticket.id()));
        assertStock(1);
    }

    private int orderStatus(TicketRef ticket) {
        return number("SELECT status FROM tb_ticket_order WHERE id = ?", ticket.orderId());
    }

    private String ticketStatus(TicketRef ticket) {
        return jdbc.queryForObject("SELECT status FROM ticket WHERE id = ?", String.class, ticket.id());
    }

    private int verificationCount(TicketRef ticket) {
        return number("SELECT COUNT(*) FROM ticket_verify WHERE ticket_id = ?", ticket.id());
    }

    private int orderCount() {
        return number("SELECT COUNT(*) FROM tb_ticket_order WHERE show_id = ?", showId);
    }

    private void assertStock(int expected) {
        assertEquals(expected, mysqlStock());
        assertEquals(Integer.toString(expected), redis.opsForValue().get(GRAB_STOCK_KEY + showId));
    }

    private int mysqlStock() {
        return number("SELECT stock FROM tb_show_stock WHERE show_id = ?", showId);
    }

    private int number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private boolean successful(JsonNode result) {
        return result.path("success").asBoolean();
    }

    private String error(JsonNode result) {
        return result.path("errorMsg").asText();
    }

    private <T> List<T> race(int workers, IntFunction<Callable<T>> tasks) throws Exception {
        var executor = Executors.newFixedThreadPool(workers);
        var ready = new CountDownLatch(workers);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<T>>(workers);
            for (int i = 0; i < workers; i++) {
                Callable<T> task = tasks.apply(i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("并发请求起跑超时");
                    }
                    return task.call();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            var results = new ArrayList<T>(workers);
            for (var future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS), "并发请求未能及时结束");
        }
    }

    private record Actor(long id, String token) {}
    private record TicketRef(long id, long orderId, String code) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class WithoutRateLimit {
        @Bean
        static BeanDefinitionRegistryPostProcessor removeRateLimitAspectInTests() {
            return registry -> {
                if (registry.containsBeanDefinition("rateLimitAspect")) {
                    registry.removeBeanDefinition("rateLimitAspect");
                }
            };
        }
    }
}
