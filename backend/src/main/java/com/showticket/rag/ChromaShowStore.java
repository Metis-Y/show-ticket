package com.showticket.rag;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Chroma v2。每个集合中，文档 ID 和 showId 都使用场次编号的字符串形式。 */
@Component
public class ChromaShowStore {

    private static final String COLLECTIONS = "/api/v2/tenants/default_tenant/databases/default_database/collections";
    private final RestClient client;
    private final double minScore;
    private final String collectionSuffix;

    public ChromaShowStore(@Value("${showticket.rag.chroma-url}") String url,
                           @Value("${showticket.rag.model}") String model,
                           @Value("${showticket.rag.min-score:0.40}") double minScore) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(2000);
        client = RestClient.builder().baseUrl(url + COLLECTIONS).requestFactory(factory).build();
        this.minScore = minScore;

        // 不同模型的向量不能混用。默认模型保留原集合名，换模型时新建独立集合。
        collectionSuffix = "BAAI/bge-m3".equals(model)
                ? "" : "_" + UUID.nameUUIDFromBytes(model.getBytes(StandardCharsets.UTF_8));
    }

    // 只有建索引时才创建集合，查询时若集合不存在就按检索异常处理。
    public String ensureCollection(String name) {
        Map<String, Object> body = Map.of(
                "name", name + collectionSuffix,
                "get_or_create", true,
                "configuration", Map.of("hnsw", Map.of("space", "cosine")));
        return post("", body).required("id").asText();
    }

    public Map<String, String> documents(String collectionId, String showId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("include", List.of("documents"));
        if (showId != null) {
            body.put("ids", List.of(showId));
        }

        JsonNode response = post("/" + collectionId + "/get", body);
        JsonNode ids = response.required("ids");
        JsonNode documents = response.required("documents");
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            result.put(ids.get(i).asText(), documents.get(i).asText());
        }
        return result;
    }

    public void upsert(String collectionId, List<String> ids, List<String> texts, List<float[]> vectors) {
        List<Map<String, String>> metadata = new ArrayList<>();
        for (String id : ids) {
            metadata.add(Map.of("showId", id));
        }

        post("/" + collectionId + "/upsert", Map.of(
                "ids", ids, "documents", texts, "embeddings", vectors, "metadatas", metadata));
    }

    public void delete(String collectionId, List<String> ids) {
        if (!ids.isEmpty()) {
            post("/" + collectionId + "/delete", Map.of("ids", ids));
        }
    }

    public List<Long> search(String name, List<Long> candidates, float[] vector) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        JsonNode collection = client.get().uri("/{name}", name + collectionSuffix).retrieve().body(JsonNode.class);
        String collectionId = collection.required("id").asText();

        List<String> allowed = new ArrayList<>();
        for (Long id : candidates) {
            allowed.add(id.toString());
        }

        // 必须先限定候选范围再取 Top K，不能先取全库前十名再过滤。
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("where", Map.of("showId", Map.of("$in", allowed)));
        body.put("query_embeddings", List.of(vector));
        body.put("n_results", Math.min(10, allowed.size()));
        body.put("include", List.of("distances"));
        JsonNode response = post("/" + collectionId + "/query", body);
        JsonNode ids = response.required("ids").required(0);
        JsonNode distances = response.required("distances").required(0);

        List<Long> matches = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i).asText();
            if (!allowed.contains(id)) {
                throw new IllegalStateException("向量结果超出候选范围");
            }
            double similarity = 1 - distances.get(i).doubleValue();
            if (similarity >= minScore) {
                matches.add(Long.valueOf(id));
            }
        }
        return matches;
    }

    private JsonNode post(String path, Object body) {
        return client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(JsonNode.class);
    }
}
