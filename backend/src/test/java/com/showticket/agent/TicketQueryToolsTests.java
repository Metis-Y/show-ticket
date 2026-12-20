package com.showticket.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.AgentOrder;
import com.showticket.dto.RecommendRequest;
import com.showticket.dto.Result;
import com.showticket.service.IRecommendationService;
import com.showticket.dto.AgentRefund;
import com.showticket.dto.AgentContext;
import com.showticket.mapper.AgentOrderMapper;
import com.showticket.service.impl.AgentTicketServiceImpl;
import com.showticket.service.impl.PermissionService;
import com.showticket.ticket.RefundEvaluator;
import com.showticket.ticket.TicketService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TicketQueryToolsTests {

    @Mock PermissionService permissions;
    @Mock AgentOrderMapper orders;
    @Mock TicketService tickets;
    @InjectMocks AgentTicketServiceImpl service;

    @Test
    void privateQueriesCheckPermissionsBeforeLookingUpData() {
        when(permissions.findCodes(7L)).thenReturn(Set.of("ticket:read"));
        assertThat(service.queryMyOrders(7L, null, null, null).getSuccess()).isFalse();
        assertThat(service.calculateRefund(7L, "3").getSuccess()).isFalse();
        assertThat(service.calculateRefund(null, "3").getSuccess()).isFalse();
        verifyNoInteractions(tickets, orders);
    }

    @Test
    void missingOrderAndMissingTicketNeverReturnAnotherUsersInformation() {
        when(permissions.findCodes(7L)).thenReturn(Set.of("order:read", "ticket:read", "order:buy"));
        assertThat(service.queryMyOrders(7L, "999", null, null).getSuccess()).isFalse();
        assertThat(service.calculateRefund(7L, "999").getSuccess()).isFalse();
        verify(orders).findOwned(7L, 999L, null, true, 0);
        verify(tickets).calculateRefund(7L, 999L);
    }

    @Test
    void agentFindsOwnedTicketThenShowsReadOnlyRefundQuote() throws Exception {
        when(permissions.findCodes(7L)).thenReturn(Set.of("order:read", "ticket:read", "order:buy"));
        AgentOrder order = new AgentOrder();
        order.setOrderId("912345678901234567");
        order.setTicketId("38");
        when(orders.findOwned(7L, 912345678901234567L, null, true, 0)).thenReturn(List.of(order));
        when(tickets.calculateRefund(7L, 38L)).thenReturn(new RefundEvaluator.Decision(
                true, "OK", null, 12345L, new BigDecimal("80"), 9876L, null, null, null));

        // 本机模拟模型依次选择查订单、按电子票试算、回答。工具注册和执行走实际 Agent。
        ObjectMapper json = new ObjectMapper();
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                String body = switch (requests.size()) {
                    case 1 -> call("a", "queryMyOrders", "{\\\"orderId\\\":\\\"912345678901234567\\\"}");
                    case 2 -> call("b", "calculateRefund", "{\\\"ticketId\\\":\\\"38\\\"}");
                    default -> """
                            data: {"id":"c","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"预计可退98.76元"},"finish_reason":"stop"}]}

                            """;
                };
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write((body + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            VenueAgent agent = new VenueAgent(mock(VenueLookup.class), json, new TicketQueryTools(service),
                    mock(IRecommendationService.class), url, "deepseek-test", "test-only");
            String question = "订单912345678901234567能退多少钱？";
            ChatMemory memory = new ChatMemory(new AgentContext(), question, 128000, 80, 4096);
            List<VenueAgent.Event> events = agent.reply(question, memory, 7L)
                    .collectList().block(Duration.ofSeconds(15));

            assertThat(requests).hasSize(3);
            String tools = requests.getFirst().get("tools").toString();
            assertThat(tools).contains("queryVenue", "queryShow", "queryMyOrders", "calculateRefund", "recommendShows",
                            "submitSpecialRefund", "queryRefundCase")
                    .doesNotContain("userId", "ticketLoginUserId", "toolContext");
            assertThat(requests.get(1).get("messages").toString()).contains("912345678901234567", "38");
            assertThat(requests.get(2).get("messages").toString()).contains("98.76")
                    .doesNotContain("confirmationToken", "ticketLoginUserId");
            assertThat(events).extracting(VenueAgent.Event::name)
                    .containsSubsequence("refund_quote", "message_delta", "done");
            AgentRefund refund = (AgentRefund) events.get(1).data();
            assertThat(refund.getRefundYuan()).isEqualByComparingTo("98.76");
            verify(tickets).calculateRefund(7L, 38L);
            verifyNoMoreInteractions(tickets);
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recommendationStreamsCardsOrStopsOnRetrievalFailure(boolean fail) throws Exception {
        IRecommendationService recommendations = mock(IRecommendationService.class);
        Result result = fail ? Result.fail("检索出错了，请稍后再试。")
                : Result.ok(Map.of("status", "OK", "shows", List.of(Map.of("showId", "23", "title", "音乐现场"))));
        when(recommendations.recommend(any())).thenReturn(result);
        ObjectMapper json = new ObjectMapper();
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                String body = requests.size() == 1
                        ? call("a", "recommendShows", "{\\\"semanticQuery\\\":\\\"轻松\\\"}")
                        : """
                        data: {"id":"b","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"音乐现场"},"finish_reason":"stop"}]}

                        """;
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write((body + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            VenueAgent agent = new VenueAgent(mock(VenueLookup.class), json, new TicketQueryTools(service),
                    recommendations, url, "deepseek-test", "test-only");
            String question = "想看点轻松的演出";
            ChatMemory memory = new ChatMemory(new AgentContext(), question, 128000, 80, 4096);
            List<VenueAgent.Event> events = agent.reply(question, memory, 7L).collectList().block(Duration.ofSeconds(15));
            JsonNode function = requests.getFirst().path("tools").findValues("function").stream()
                    .filter(tool -> "recommendShows".equals(tool.path("name").asText()))
                    .findFirst().orElseThrow();
            assertThat(function.at("/parameters/properties").size()).isEqualTo(10);
            assertThat(function.at("/parameters/required").size()).isZero();
            RecommendRequest expected = new RecommendRequest();
            expected.setSemanticQuery("轻松");
            verify(recommendations).recommend(expected);
            if (fail) {
                assertThat(events).extracting(VenueAgent.Event::name).containsExactly("start", "error");
                assertThat(events.getLast()).isEqualTo(VenueAgent.Event.error("检索出错了，请稍后再试。"));
                assertThat(requests).hasSize(1);
            } else {
                assertThat(events).extracting(VenueAgent.Event::name)
                        .containsExactly("start", "show_cards", "message_delta", "done");
                assertThat(events.get(1).data()).isEqualTo(json.valueToTree(result.getData()));
                assertThat(requests.getLast().path("messages").toString()).contains("音乐现场");
            }
        } finally {
            server.stop(0);
        }
    }

    private String call(String id, String name, String arguments) {
        return """
                data: {"id":"%1$s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"%1$s","type":"function","function":{"name":"%2$s","arguments":"%3$s"}}]}}]}

                data: {"id":"%1$s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                """.formatted(id, name, arguments);
    }
}
