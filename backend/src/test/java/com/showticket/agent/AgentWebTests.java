package com.showticket.agent;

import com.showticket.config.SecurityConfig;
import com.showticket.dto.AgentContext;
import com.showticket.service.impl.AgentChatServiceImpl;
import com.showticket.service.impl.AgentContextStore;
import org.junit.jupiter.api.BeforeEach;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.misc.CompletableFutureWrapper;
import com.showticket.entity.Venue;
import com.showticket.service.IAgentTicketService;
import com.showticket.service.IRecommendationService;
import com.showticket.mapper.VenueMapper;
import com.showticket.service.impl.PermissionService;
import com.showticket.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@WebMvcTest(controllers = AgentController.class, properties = {
        "jwt.secret=tests-only-signing-key-0123456789012345",
        "showticket.ai.base-url=", "showticket.ai.model=", "showticket.ai.api-key="})
@ContextConfiguration(classes = {SecurityConfig.class, JwtUtil.class, AgentController.class,
        VenueAgent.class, VenueLookup.class, TicketQueryTools.class, AgentChatServiceImpl.class})
class AgentWebTests {
    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwt;
    @MockitoBean PermissionService permissions;
    @MockitoBean VenueMapper venues;
    @MockitoBean IAgentTicketService ticketService;
    @MockitoBean IRecommendationService recommendations;
    @MockitoBean AgentContextStore store;
    @MockitoBean RedissonClient redisson;
    private final RLock lock = mock(RLock.class);

    @BeforeEach
    void prepare() {
        when(redisson.getLock("agent:lock:15")).thenReturn(lock);
        when(lock.tryLockAsync(anyLong())).thenReturn(new CompletableFutureWrapper<>(true));
        when(store.load(15L)).thenReturn(new AgentContext());
    }

    @Test
    void requiresLoginAndRejectsInvalidQuestionsBeforeStreaming() throws Exception {
        mvc.perform(post("/agent/chat").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(chat("  ")).andExpect(status().isBadRequest());
        mvc.perform(chat("a".repeat(501))).andExpect(status().isBadRequest());
        mvc.perform(get("/agent/history")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/agent/history")).andExpect(status().isUnauthorized());
        verifyNoInteractions(venues);
    }

    @Test
    void streamsOnlyPublicVenueDataAndTerminates() throws Exception {
        when(venues.findForAssistant(null, "上海大剧院")).thenReturn(List.of(
                new Venue().setId(3L).setName("上海大剧院").setAddress("人民大道300号").setOpenHours("10:00-21:30")));
        String body = stream("上海大剧院在哪里？");
        assertThat(body).contains("event:start", "\"mode\":\"local\"", "event:venue_cards", "人民大道300号",
                "10:00-21:30", "event:done").containsOnlyOnce("event:done").doesNotContain("event:error");
        assertThat(body.split("event:message_delta")).hasSize(3);
        verify(store).save(eq(15L), any(), any());
    }

    @Test
    void followUpUsesStoredIdAndClearingRequiresSameLock() throws Exception {
        AgentContext context = new AgentContext();
        context.setVenueId(3L);
        when(store.load(15L)).thenReturn(context);
        when(venues.findForAssistant(3L, "3")).thenReturn(List.of(
                new Venue().setId(3L).setName("上海大剧院").setOpenHours("10:00-21:30")));
        assertThat(stream("那里几点开门？")).contains("10:00-21:30");

        String token = jwt.issueAccess(15L, "test", null);
        mvc.perform(delete("/agent/history").header("authorization", token))
                .andExpect(jsonPath("$.success").value(false));
        verify(store, never()).clear(anyLong());
        when(lock.tryLock()).thenReturn(true);
        mvc.perform(delete("/agent/history?userId=21").header("authorization", token))
                .andExpect(jsonPath("$.success").value(true));
        verify(store).clear(15L);
    }

    @Test
    void missingVenueAndFailureHaveDifferentOutcomes() throws Exception {
        assertThat(stream("不存在的剧院")).contains("NOT_FOUND", "event:done");
        when(venues.findForAssistant(null, "剧院")).thenThrow(new IllegalStateException("private details"));
        assertThat(stream("剧院")).contains("event:error").doesNotContain("event:done", "private details");
        verify(store, times(1)).save(eq(15L), any(), any());
    }

    private MockHttpServletRequestBuilder chat(String message) {
        return post("/agent/chat").contentType(MediaType.APPLICATION_JSON)
                .header("authorization", jwt.issueAccess(15L, "test", null))
                .content("{\"message\":\"" + message + "\"}");
    }

    private String stream(String message) throws Exception {
        var started = mvc.perform(chat(message)).andExpect(request().asyncStarted()).andReturn();
        return mvc.perform(asyncDispatch(started)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
