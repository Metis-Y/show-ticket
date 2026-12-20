package com.showticket.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.RecommendRequest;
import com.showticket.dto.Result;
import com.showticket.dto.ShowSummary;
import com.showticket.mapper.ShowMapper;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.rag.ShowIndexService;
import com.showticket.service.impl.RecommendationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecommendationTests {

    @Mock ShowMapper mapper;
    @Mock ShowEmbedding embedding;
    @Mock ChromaShowStore store;
    @InjectMocks RecommendationServiceImpl service;

    private final RecommendRequest request = new RecommendRequest();
    private final float[] vector = {1, 0};

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(service, "clock", Clock.systemUTC());
        service.buildWorkflow();
    }

    @Test
    void directQueryUsesYuanAndPreservesSqlOrderWithoutCallingEmbedding() {
        request.setCity("上海");
        request.setMaxPrice(new BigDecimal("98.76"));
        request.setStart("2027-01-02");
        request.setEnd("2027-01-03");
        assertThat(request.toQuery().getMaxPriceFen()).isEqualTo(9876L);
        when(mapper.findCandidateIds(eq(request.toQuery()), any(), eq(false))).thenReturn(List.of(2L, 1L));
        when(mapper.recheckCandidates(any(), any(), eq(List.of(2L, 1L)))).thenReturn(List.of(show(1), show(2)));

        JsonNode data = recommend();
        assertThat(data.at("/shows/0/showId").asText()).isEqualTo("2");
        assertThat(data.at("/shows/0/priceYuan").asText()).isEqualTo("90.25");
        verifyNoInteractions(embedding, store);
    }

    @Test
    void semanticQueryEmbedsOnlyPreferenceAndRechecksRankedShows() {
        request.setCity("上海");
        request.setMaxPrice(new BigDecimal("300"));
        request.setSemanticQuery("轻松");
        List<Long> candidates = LongStream.rangeClosed(1, 1000).boxed().toList();
        when(mapper.findCandidateIds(eq(request.toQuery()), any(), eq(false))).thenReturn(candidates);
        when(embedding.embed(List.of("轻松"))).thenReturn(List.of(vector));
        List<Long> ranked = List.of(20L, 1000L, 8L);
        when(store.search(ShowIndexService.CONTENT, candidates, vector)).thenReturn(ranked);
        // 第 20 场在复核时已售罄，其他场次仍按 Chroma 的顺序展示。
        when(mapper.recheckCandidates(eq(request.toQuery()), any(), eq(ranked)))
                .thenReturn(List.of(show(8), show(1000)));

        JsonNode data = recommend();
        verify(embedding, only()).embed(List.of("轻松"));
        verify(store, only()).search(ShowIndexService.CONTENT, candidates, vector);
        assertThat(data.get("shows").size()).isEqualTo(2);
        assertThat(data.at("/shows/0/showId").asText()).isEqualTo("1000");
        assertThat(data.at("/shows/1/showId").asText()).isEqualTo("8");
    }

    @Test
    void specialTermsComeFromCurrentMysqlRow() {
        request.setSemanticQuery("住院");
        request.setSearchSpecialRules(true);
        when(mapper.findCandidateIds(any(), any(), eq(true))).thenReturn(List.of(3L));
        when(embedding.embed(List.of("住院"))).thenReturn(List.of(vector));
        when(store.search(ShowIndexService.SPECIAL_RULES, List.of(3L), vector)).thenReturn(List.of(3L));
        ShowSummary current = show(3);
        current.setSpecialRules("住院可凭证明申请复核");
        when(mapper.recheckCandidates(any(), any(), any())).thenReturn(List.of(current));

        assertThat(recommend().at("/shows/0/specialRules").asText()).isEqualTo(current.getSpecialRules());
        verify(embedding, only()).embed(List.of("住院"));
    }

    @Test
    void emptyCandidatesNoSemanticMatchAndOutageAreDifferent() {
        request.setSemanticQuery("安静");
        when(mapper.findCandidateIds(any(), any(), eq(false))).thenReturn(List.of(), List.of(1L));
        assertThat(recommend().path("status").asText()).isEqualTo("NO_CANDIDATES");
        verifyNoInteractions(embedding, store);

        when(embedding.embed(List.of("安静"))).thenReturn(List.of(vector));
        when(store.search(ShowIndexService.CONTENT, List.of(1L), vector))
                .thenReturn(List.of()).thenThrow(new IllegalStateException());
        assertThat(recommend().path("status").asText()).isEqualTo("NO_MATCH");
        assertThat(service.recommend(request).getErrorMsg()).isEqualTo("检索出错了，请稍后再试。");
        verify(store, times(2)).search(ShowIndexService.CONTENT, List.of(1L), vector);
        verify(mapper, never()).recheckCandidates(any(), any(), any());
    }

    private JsonNode recommend() {
        Result result = service.recommend(request);
        assertThat(result.getSuccess()).as(result.getErrorMsg()).isTrue();
        return new ObjectMapper().valueToTree(result.getData());
    }

    private ShowSummary show(long id) {
        ShowSummary row = new ShowSummary();
        row.setId(id);
        row.setVenueId(1L);
        row.setStartTime(LocalDateTime.of(2027, 1, 2, 20, 0));
        row.setPayValue(9025L);
        return row;
    }
}
