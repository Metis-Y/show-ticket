package com.showticket.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.showticket.dto.RefundRules;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import com.showticket.entity.Show;
import com.showticket.entity.Venue;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.VenueMapper;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.rag.ShowIndexService;
import com.showticket.service.IShowService;
import com.showticket.ticket.RefundEvaluator;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 用评测快照替换场馆和演出查询，保留正式推荐工作流。 */
class AgentCatalog {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final Map<Long, Venue> venues = new HashMap<>();
    private final Map<Long, ShowSummary> shows = new HashMap<>();
    private final Map<Long, RefundRules> policies = new HashMap<>();
    private final RefundEvaluator refunds = new RefundEvaluator();
    private final LocalDateTime now;
    private final RagSnapshot snapshot;
    final String indexId;

    AgentCatalog(ObjectMapper json, Environment env) throws Exception {
        byte[] data = EvaluationFiles.read("catalog.json");
        snapshot = json.readValue(data, RagSnapshot.class);
        now = LocalDateTime.parse(snapshot.asOf(), DATE);
        indexId = EvaluationFiles.fingerprint(data, env.getRequiredProperty("showticket.rag.model"),
                env.getProperty("showticket.rag.base-url"));

        ObjectMapper reader = json.copy().registerModule(new SimpleModule()
                .addDeserializer(LocalDateTime.class, new LocalDateTimeDeserializer(DATE)));
        JsonNode catalog = reader.readTree(data);
        for (JsonNode node : catalog.get("venues")) {
            Venue venue = reader.treeToValue(node, Venue.class);
            venues.put(venue.getId(), venue);
        }
        for (JsonNode node : catalog.get("shows")) {
            ShowSummary row = reader.treeToValue(node, ShowSummary.class);
            row.setAddress(venues.get(row.getVenueId()).getAddress());
            row.setPayValue(node.get("priceFen").asLong());
            row.setBeginTime(LocalDateTime.parse(node.get("saleStart").asText(), DATE));
            row.setEndTime(LocalDateTime.parse(node.get("saleEnd").asText(), DATE));
            row.setSaleState(saleState(row));
            shows.put(row.getId(), row);

            JsonNode policy = node.get("refundPolicy");
            RefundRules rules = new RefundRules(policy.get("enabled").asBoolean() ? 1 : 0,
                    reader.treeToValue(policy.get("deadlineHours"), Integer.class), row.getSpecialRules(),
                    Arrays.asList(reader.treeToValue(policy.get("tiers"), RefundRules.Tier[].class))).validated();
            policies.put(row.getId(), rules);
            row.setRefundDescription(refunds.describe(schedule(row), rules));
        }
    }

    @Bean
    Clock clock() {
        ZoneId zone = ZoneId.of(snapshot.zoneId());
        return Clock.fixed(now.atZone(zone).toInstant(), zone);
    }

    ShowSummary show(long id) {
        return shows.get(id);
    }

    private ShowQuery.SaleState saleState(ShowSummary row) {
        if (!now.isBefore(row.getFinishTime())) return ShowQuery.SaleState.ENDED;
        if (!now.isBefore(row.getStartTime()) || now.isAfter(row.getEndTime())) return ShowQuery.SaleState.STOPPED;
        if (now.isBefore(row.getBeginTime())) return ShowQuery.SaleState.UPCOMING;
        return row.getStock() == 0 ? ShowQuery.SaleState.SOLD_OUT : ShowQuery.SaleState.ON_SALE;
    }

    private Show schedule(ShowSummary row) {
        return new Show().setStartTime(row.getStartTime()).setFinishTime(row.getFinishTime())
                .setPayValue(row.getPayValue());
    }

    RefundEvaluator.Decision quote(long showId, long paidFen) {
        return refunds.decide(schedule(show(showId)), policies.get(showId), paidFen, now);
    }

    @Bean
    VenueMapper venueMapper() {
        VenueMapper mapper = mock(VenueMapper.class);
        when(mapper.findForAssistant(any(), anyString())).thenAnswer(call -> {
            Long id = call.getArgument(0);
            String name = call.getArgument(1);
            return venues.values().stream()
                    .filter(v -> id != null ? id.equals(v.getId()) : v.getName().contains(name))
                    .sorted(Comparator.comparing(Venue::getId)).limit(6).toList();
        });
        return mapper;
    }

    @Bean
    IShowService showService() {
        IShowService service = mock(IShowService.class);
        when(service.findForAssistant(any(), any())).thenAnswer(call -> {
            Long id = call.getArgument(0);
            String name = call.getArgument(1);
            if (id != null) return shows.containsKey(id) ? List.of(show(id)) : List.of();
            return shows.values().stream().filter(row -> row.getStartTime().isAfter(now))
                    .filter(row -> row.getTitle().contains(name) || row.getVenueName().contains(name)
                            || row.getSubTitle() != null && row.getSubTitle().contains(name))
                    .sorted(Comparator.comparing(ShowSummary::getStartTime).thenComparing(ShowSummary::getId))
                    .limit(6).toList();
        });
        return service;
    }

    @Bean
    ShowMapper showMapper() {
        ShowMapper mapper = mock(ShowMapper.class);
        when(mapper.findCandidateIds(any(), any(), anyBoolean())).thenAnswer(call -> {
            ShowQuery query = call.getArgument(0);
            boolean special = call.getArgument(2);
            return snapshot.candidates(query, special).keySet().stream()
                    .sorted(Comparator.comparing((Long id) -> show(id).getStartTime()).thenComparingLong(id -> id))
                    .toList();
        });
        when(mapper.recheckCandidates(any(), any(), anyList())).thenAnswer(call -> {
            List<Long> ids = call.getArgument(2);
            return ids.stream().map(shows::get).toList();
        });
        return mapper;
    }

    // 两处都用与 06.3.1 相同的集合名，避免查询或写入线上索引。
    @Bean
    ChromaShowStore store(Environment env) {
        return new ChromaShowStore(env.getRequiredProperty("showticket.rag.chroma-url"),
                env.getRequiredProperty("showticket.rag.model"), env.getProperty("showticket.rag.min-score", Double.class, 0.4)) {
            @Override
            public List<Long> search(String name, List<Long> candidates, float[] vector) {
                String group = ShowIndexService.SPECIAL_RULES.equals(name) ? "rules" : "content";
                return super.search("eval_" + group + "_" + indexId, candidates, vector);
            }
        };
    }

    // 在模型调用之前准备索引，避免首次向量化占用工具的 5 秒执行时间。
    void prepare(String group, ChromaShowStore store, ShowEmbedding embedding) {
        if (group == null) return;
        var docs = snapshot.candidates(new ShowQuery(), "rules".equals(group));
        RagSnapshot.index("eval_" + group + "_" + indexId, docs, store, embedding);
    }
}
