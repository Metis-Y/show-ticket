package com.showticket.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.entity.Venue;
import com.showticket.service.IAgentTicketService;
import com.showticket.service.IRecommendationService;
import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import com.showticket.mapper.VenueMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VenueAgentTests {
    private final ObjectMapper json = new ObjectMapper();
    private final VenueMapper mapper = mock(VenueMapper.class);
    private final VenueLookup lookup = new VenueLookup(mapper);
    private final IAgentTicketService service = mock(IAgentTicketService.class);
    private final TicketQueryTools tools = new TicketQueryTools(service);

    @Test
    void deepSeekDisablesThinkingAndStreamsToolResultWithoutExposingArguments() throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                String body = requests.size() == 1 ? """
                        data: {"id":"a","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call1","type":"function","function":{"name":"queryVenue","arguments":"{\\"keyword\\":\\"上海大剧院\\"}"}}]}}]}

                        data: {"id":"a","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                        """ : """
                        data: {"id":"b","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"人民大道"}}]}

                        data: {"id":"b","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"300号"}}]}

                        data: {"id":"b","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                        data: {"id":"b","object":"chat.completion.chunk","choices":[],"usage":{"prompt_tokens":4500,"completion_tokens":20,"total_tokens":4520}}

                        """;
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write((body + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            when(mapper.findForAssistant(null, "上海大剧院")).thenReturn(List.of(new Venue().setId(3L)
                    .setName("上海大剧院").setAddress("人民大道300号").setOpenHours("10:00-21:30").setSold(19348)));
            var agent = new VenueAgent(lookup, json, tools, mock(IRecommendationService.class), "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/",
                    "deepseek-test", "mock-key");
            AgentContext context = new AgentContext();
            AgentTurn old = new AgentTurn();
            old.setQuestion("我想去上海看演出");
            old.setAnswer("你喜欢哪个剧院？");
            old.setId(1L);
            context.getMessages().add(old);
            context.setTokenCount(20);
            ChatMemory memory = new ChatMemory(context, "上海大剧院在哪里？", 128000, 80, 4096);
            var events = agent.reply("上海大剧院在哪里？", memory).doOnNext(memory::collect)
                    .collectList().block(Duration.ofSeconds(15));
            assertThat(events).extracting(VenueAgent.Event::name)
                    .containsExactly("start", "venue_cards", "message_delta", "message_delta", "done");
            assertThat(events.get(2)).isEqualTo(VenueAgent.Event.text("人民大道"));
            assertThat(events.get(3)).isEqualTo(VenueAgent.Event.text("300号"));
            assertThat(requests).hasSize(2).allSatisfy(request -> {
                assertThat(request.at("/thinking/type").asText()).isEqualTo("disabled");
                assertThat(request.path("stream").asBoolean()).isTrue();
                assertThat(request.at("/tools/0/function/name").asText()).isEqualTo("queryVenue");
                assertThat(request.toString()).doesNotContain("mock-key", "19348");
            });
            assertThat(requests.getLast().get("messages").toString()).contains("10:00-21:30");
            verify(mapper).findForAssistant(null, "上海大剧院");
            assertThat(requests.getFirst().get("messages").toString()).contains("我想去上海看演出");
            AgentTurn completed = memory.finish();
            // 校准值来自模拟 usage（prompt=4500），这里只约束“明显高于兜底估算且不超过原始 prompt”。
            assertThat(context.getTokenCount()).isBetween(1000, 4519);
            assertThat(context.getVenueId()).isEqualTo(3L);

            completed.setId(2L);
            context.getMessages().add(completed);
            context.setTokenCount(102400);
            ChatMemory next = new ChatMemory(context, "那里呢？", 128000, 80, 4096);
            agent.reply("那里呢？", next).collectList().block(Duration.ofSeconds(15));
            assertThat(requests).hasSize(4);
            assertThat(requests.get(2).path("tools").isEmpty()).isTrue();
            assertThat(requests.get(2).path("messages").toString()).contains("我想去上海看演出").doesNotContain("那里呢？");
            assertThat(context.getSummaryTurnId()).isEqualTo(2L);
            assertThat(context.getMessages()).isEmpty();
            assertThat(requests.getLast().path("messages").toString())
                    .contains("历史对话摘要", "那里呢？", "上海大剧院").doesNotContain("我想去上海看演出", "10:00-21:30");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void exactNamePreferredAndDuplicateNamesRequireClarification() {
        var venue = new Venue().setId(8L).setName("博物馆");
        var east = new Venue().setId(9L).setName("博物馆东馆");
        when(mapper.findForAssistant(null, "博物馆")).thenReturn(List.of(venue, east));
        assertThat(lookup.localQuery("请问博物馆的地址在哪里？").venues()).extracting(VenueLookup.Card::id)
                .containsExactly("8");
        when(mapper.findForAssistant(null, "博物馆")).thenReturn(List.of(venue, new Venue().setId(10L).setName("博物馆")));
        assertThat(lookup.localQuery("博物馆").status()).isEqualTo("AMBIGUOUS");
        when(mapper.findForAssistant(9L, "9")).thenReturn(List.of(east));
        assertThat(lookup.localQuery("9").venues().getFirst().name()).isEqualTo("博物馆东馆");
    }

    @Test
    void emptyOrInvalidInputCannotListAllVenuesAndPartialConfigDoesNotFallBack() {
        assertThat(lookup.localQuery("请问营业时间？").status()).isEqualTo("NEED_NAME");
        assertThat(lookup.localQuery("9".repeat(40)).status()).isEqualTo("NEED_NAME");
        var agent = new VenueAgent(lookup, json, tools, mock(IRecommendationService.class), "", "deepseek-test", "");
        assertThat(agent.reply("剧院").collectList().block()).extracting(VenueAgent.Event::name).containsExactly("error");
        verifyNoInteractions(mapper);
    }
}
