package com.showticket.service.impl;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.showticket.dto.RecommendCard;
import com.showticket.dto.RecommendRequest;
import com.showticket.dto.Result;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import com.showticket.mapper.ShowMapper;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.rag.ShowIndexService;
import com.showticket.service.IRecommendationService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeActionWithConfig.node_async;

@Slf4j
@Service
public class RecommendationServiceImpl implements IRecommendationService {

    @Resource
    private ShowMapper showMapper;
    @Resource
    private ShowEmbedding embedding;
    @Resource
    private ChromaShowStore store;
    @Resource
    private Clock clock;

    private CompiledGraph workflow;

    //工作流编排
    @PostConstruct
    public void buildWorkflow() throws GraphStateException {
        StateGraph graph = new StateGraph();
        graph.addNode("filter", node_async(this::filter));
        graph.addNode("search", node_async(this::search));
        graph.addNode("recheck", node_async(this::recheck));

        graph.addEdge(StateGraph.START, "filter");
        // 没有偏好时，直接按 MySQL 的开演时间顺序复核。
        graph.addConditionalEdges("filter", edge_async(state -> state.value("route", "empty")), Map.of(
                "empty", StateGraph.END,
                "direct", "recheck",
                "semantic", "search"));

        // 语义检索没有命中或发生异常时直接结束，不能退回原始候选集。
        graph.addConditionalEdges("search", edge_async(this::afterSearch), Map.of(
                "stop", StateGraph.END,
                "matched", "recheck"));
        graph.addEdge("recheck", StateGraph.END);
        // 对话记忆由助手管理。推荐每次从头执行，不恢复上次的排名、卡片或失败标记。
        CompileConfig config = CompileConfig.builder().saverConfig(new SaverConfig()).build();
        workflow = graph.compile(config);
    }

    @Override
    public Result recommend(RecommendRequest request) {
        ShowQuery query;
        try {
            query = request.toQuery();
        } catch (DateTimeParseException | ArithmeticException e) {
            return Result.fail("请检查日期或票价，金额最多保留两位小数");
        }
        String error = query.validate();
        if (error != null) {
            return Result.fail(error);
        }

        boolean special = Boolean.TRUE.equals(request.getSearchSpecialRules());
        String preference = Objects.toString(request.getSemanticQuery(), "").strip();
        if (special && preference.isEmpty()) {
            return Result.fail("请补充需要查询的特殊退票事由");
        }

        String requestId = UUID.randomUUID().toString();
        RunnableConfig config = RunnableConfig.builder()
                .addMetadata("filterQuery", query)
                .addMetadata("requestId", requestId)
                .build();
        Map<String, Object> input = Map.of("preference", preference, "special", special);
        Span span = Span.current();
        try {
            OverAllState result = workflow.invoke(input, config).orElseThrow();
            List<Long> candidates = result.value("candidates", List.of());
            span.setAttribute("langfuse.observation.metadata.route", result.value("route", "empty"));
            span.setAttribute("langfuse.observation.metadata.candidates", candidates.size());
            span.setAttribute("langfuse.observation.metadata.specialRules", special);
            if (result.value("searchFailed", false)) {
                span.setStatus(StatusCode.ERROR, "SEARCH_ERROR");
                return Result.fail("检索出错了，请稍后再试。");
            }

            List<RecommendCard> cards = candidates.isEmpty() ? List.of() : result.value("cards", List.of());
            String status = "OK";
            if (candidates.isEmpty()) {
                status = "NO_CANDIDATES";
            } else if (cards.isEmpty()) {
                status = "NO_MATCH";
            }
            span.setAttribute("langfuse.observation.metadata.status", status);
            log.info("演出推荐，requestId={}，路径={}，候选数={}，返回数={}，状态={}",
                    requestId, result.value("route", "empty"), candidates.size(), cards.size(), status);
            return Result.ok(Map.of("status", status, "shows", cards));
        } catch (RuntimeException e) {
            span.setStatus(StatusCode.ERROR);
            log.warn("推荐查询异常，requestId={}，异常类型={}", requestId, e.getClass().getSimpleName());
            return Result.fail("暂时无法查询演出，请稍后再试。");
        }
    }

    private Map<String, Object> filter(OverAllState state, RunnableConfig config) {
        ShowQuery query = (ShowQuery) config.metadata("filterQuery").orElseThrow();
        boolean special = state.value("special", false);
        List<Long> ids = showMapper.findCandidateIds(query, now(), special);

        String route = "direct";
        if (ids.isEmpty()) {
            route = "empty";
        } else if (!state.value("preference", "").isBlank()) {
            route = "semantic";
        }
        return Map.of("candidates", ids, "route", route);
    }

    private Map<String, Object> search(OverAllState state, RunnableConfig config) {
        String collection = state.value("special", false)
                ? ShowIndexService.SPECIAL_RULES : ShowIndexService.CONTENT;
        try {
            // 演出向量已在建索引时生成。这里仅向量化用户偏好，场次 ID 用来限定检索范围。
            List<Long> candidateIds = state.value("candidates", List.of());
            String preference = state.value("preference", "");
            float[] queryVector = embedding.embed(List.of(preference)).getFirst();
            List<Long> ranked = store.search(collection, candidateIds, queryVector);
            return Map.of("ranked", ranked);
        } catch (RuntimeException e) {
            log.warn("语义检索失败，requestId={}，路径=semantic，状态=SEARCH_ERROR，异常类型={}",
                    config.metadata("requestId").orElse(""), e.getClass().getSimpleName());
            return Map.of("searchFailed", true);
        }
    }

    private String afterSearch(OverAllState state) {
        if (state.value("searchFailed", false) || state.value("ranked", List.of()).isEmpty()) {
            return "stop";
        }
        return "matched";
    }

    private Map<String, Object> recheck(OverAllState state, RunnableConfig config) {
        List<Long> candidates = state.value("candidates", List.of());
        List<Long> ranked = state.value("ranked", candidates);
        // 纯条件查询沿用开演时间排序，向量查询保留相似度排序。
        List<Long> top = ranked.subList(0, Math.min(10, ranked.size()));
        ShowQuery query = (ShowQuery) config.metadata("filterQuery").orElseThrow();
        boolean special = state.value("special", false);
        Map<Long, ShowSummary> latest = new HashMap<>();
        for (ShowSummary row : showMapper.recheckCandidates(query, now(), top)) {
            if (special && !StringUtils.hasText(row.getSpecialRules())) {
                continue;
            }
            latest.put(row.getId(), row);
        }

        List<RecommendCard> cards = new ArrayList<>();
        for (Long id : top) {
            ShowSummary show = latest.get(id);
            if (show != null) {
                cards.add(RecommendCard.from(show, special));
            }
            if (cards.size() == 5) {
                break;
            }
        }
        return Map.of("cards", cards);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }
}
