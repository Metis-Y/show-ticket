package com.showticket.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 仅评测使用，不改变正式推荐流程。 */
class RerankClient {

    private final RestClient client;
    private final String model;

    RerankClient(@Value("${showticket.rerank.base-url:}") String url,
                 @Value("${showticket.rerank.model:}") String model,
                 @Value("${showticket.rerank.api-key:}") String key) {
        if (url.isBlank() || model.isBlank() || key.isBlank()) {
            throw new IllegalStateException("请先配置 showticket.rerank 的地址、模型和密钥");
        }
        this.model = model.strip();
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(15000);
        client = RestClient.builder().baseUrl(url.strip().replaceFirst("/+$", ""))
                .requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(key.strip()))
                .build();
    }

    List<Long> topFive(String query, List<Long> ids, Map<Long, String> documents) {
        if (ids.size() < 2) return ids;

        int size = Math.min(5, ids.size());
        List<String> texts = ids.stream().map(documents::get).toList();
        JsonNode response = client.post().uri("/rerank")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "query", query, "documents", texts,
                        "top_n", size, "return_documents", false))
                .retrieve().body(JsonNode.class);

        if (response == null || !response.path("results").isArray() || response.path("results").size() != size) {
            throw new IllegalStateException("重排序返回条数不符");
        }
        List<Long> ranked = new ArrayList<>();
        for (JsonNode row : response.path("results")) {
            // index 是传入 documents 的下标，两个场次的文本可能完全相同。
            JsonNode index = row.path("index");
            if (!index.isInt() || index.asInt() < 0 || index.asInt() >= ids.size()) {
                throw new IllegalStateException("重排序下标无效");
            }
            Long id = ids.get(index.asInt());
            if (ranked.contains(id)) {
                throw new IllegalStateException("重排序返回重复下标");
            }
            ranked.add(id);
        }
        return ranked;
    }
}
