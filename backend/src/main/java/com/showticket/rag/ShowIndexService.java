package com.showticket.rag;

import com.showticket.dto.ShowSummary;
import com.showticket.mapper.ShowMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ShowIndexService {

    public static final String CONTENT = "show_content";
    public static final String SPECIAL_RULES = "refund_special_rules";
    private static final int BATCH_SIZE = 10;

    @Resource
    private ShowMapper showMapper;
    @Resource
    private ShowEmbedding embedding;
    @Resource
    private ChromaShowStore store;

    /** 不传编号时全量对账。只向量化新增或文本改变的场次。 */
    public synchronized void sync(Long showId) {
        List<ShowSummary> shows = showMapper.findIndexDocuments(showId);
        Map<String, String> content = new LinkedHashMap<>();
        Map<String, String> rules = new LinkedHashMap<>();

        for (ShowSummary show : shows) {
            String id = show.getId().toString();
            StringBuilder text = new StringBuilder(show.getTitle());
            append(text, show.getSubTitle());
            append(text, show.getTags());
            append(text, show.getDescription());
            content.put(id, text.toString());

            if (StringUtils.hasText(show.getSpecialRules())) {
                rules.put(id, show.getSpecialRules().strip());
            }
        }

        String scope = showId == null ? null : showId.toString();
        update(CONTENT, scope, content);
        update(SPECIAL_RULES, scope, rules);
    }

    private void append(StringBuilder text, String field) {
        if (StringUtils.hasText(field)) {
            text.append("\n").append(field.strip());
        }
    }

    private void update(String name, String scope, Map<String, String> latest) {
        String collectionId = store.ensureCollection(name);
        Map<String, String> previous = store.documents(collectionId, scope);
        List<String> ids = new ArrayList<>();
        List<String> texts = new ArrayList<>();

        for (Map.Entry<String, String> entry : latest.entrySet()) {
            String oldText = previous.remove(entry.getKey());
            if (entry.getValue().equals(oldText)) {
                continue;
            }

            ids.add(entry.getKey());
            texts.add(entry.getValue());
            if (ids.size() == BATCH_SIZE) {
                store.upsert(collectionId, ids, texts, embedding.embed(texts));
                ids = new ArrayList<>();
                texts = new ArrayList<>();
            }
        }
        if (!ids.isEmpty()) {
            store.upsert(collectionId, ids, texts, embedding.embed(texts));
        }

        // 剩下的 ID 已下架、被删除，或该场次不再有特殊条款。
        store.delete(collectionId, new ArrayList<>(previous.keySet()));
    }
}
