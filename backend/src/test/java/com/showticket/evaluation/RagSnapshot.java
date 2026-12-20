package com.showticket.evaluation;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.showticket.dto.ShowQuery;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 固定售票状态，在快照上复现 ShowMapper 的筛选条件。 */
@JsonIgnoreProperties(ignoreUnknown = true)
record RagSnapshot(String asOf, String zoneId, List<Show> shows) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Show(long id, String title, String subTitle, String tags, String description,
                String city, String area, long venueId, int type, long priceFen,
                @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startTime,
                boolean onSale, String specialRules) {

        boolean matches(ShowQuery filter) {
            if (!onSale) return false;
            if (filter.getCity() != null && !filter.getCity().equals(city)) return false;
            if (filter.getArea() != null && !filter.getArea().equals(area)) return false;
            if (filter.getVenueId() != null && filter.getVenueId() != venueId) return false;
            if (filter.getType() != null && filter.getType() != type) return false;
            if (filter.getMinPriceFen() != null && priceFen < filter.getMinPriceFen()) return false;
            if (filter.getMaxPriceFen() != null && priceFen > filter.getMaxPriceFen()) return false;
            if (filter.getStart() != null && startTime.isBefore(filter.getStart())) return false;
            return filter.getEnd() == null || startTime.isBefore(filter.getEnd());
        }

        // 与 ShowIndexService 保持相同的文档字段和顺序。
        String content() {
            return Stream.of(title, subTitle, tags, description)
                    .filter(StringUtils::hasText).map(String::strip)
                    .collect(Collectors.joining("\n"));
        }
    }

    Map<Long, String> candidates(ShowQuery filter, boolean special) {
        Map<Long, String> docs = new LinkedHashMap<>();
        for (Show show : shows) {
            if (!show.matches(filter)) continue;
            if (special && !StringUtils.hasText(show.specialRules())) continue;
            docs.put(show.id(), special ? show.specialRules().strip() : show.content());
        }
        return docs;
    }

    // 只补本轮需要的文档。多场演出使用相同条款时，向量算一次，仍按场次分别写入。
    static void index(String name, Map<Long, String> docs, ChromaShowStore store, ShowEmbedding embedding) {
        String collection = store.ensureCollection(name);
        Map<String, String> indexed = store.documents(collection, null);
        Map<String, List<String>> pending = new LinkedHashMap<>();
        docs.forEach((id, text) -> {
            String key = id.toString();
            if (!text.equals(indexed.get(key))) {
                pending.computeIfAbsent(text, ignored -> new ArrayList<>()).add(key);
            }
        });

        System.out.printf("%s 本轮候选 %d 场，新增或变更文本 %d 条%n", name, docs.size(), pending.size());
        List<String> texts = new ArrayList<>(pending.keySet());
        for (int start = 0; start < texts.size(); start += 10) {
            List<String> batch = texts.subList(start, Math.min(start + 10, texts.size()));
            List<float[]> vectors = embedding.embed(batch);
            List<String> ids = new ArrayList<>();
            List<String> documents = new ArrayList<>();
            List<float[]> values = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                String text = batch.get(i);
                for (String id : pending.get(text)) {
                    ids.add(id);
                    documents.add(text);
                    values.add(vectors.get(i));
                }
            }
            store.upsert(collection, ids, documents, values);
        }
    }
}
