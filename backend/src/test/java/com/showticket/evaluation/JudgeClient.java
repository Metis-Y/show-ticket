package com.showticket.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.evaluation.AgentReport.Turn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class JudgeClient {

    record Verdict(int turn, boolean correct, boolean hallucination, String reason) {}

    private final ObjectMapper json;
    private final RestClient client;
    final String model;
    final String prompt;

    JudgeClient(ObjectMapper json, @Value("${showticket.judge.base-url:}") String url,
                @Value("${showticket.judge.model:}") String model,
                @Value("${showticket.judge.api-key:}") String key) throws IOException {
        if (url.isBlank() || model.isBlank() || key.isBlank()) {
            throw new IllegalArgumentException("请先配置 showticket.judge 的地址、模型和 API Key");
        }
        this.json = json;
        this.model = model.strip();
        this.prompt = new String(EvaluationFiles.read("judge.txt"), StandardCharsets.UTF_8);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        client = RestClient.builder()
                .baseUrl(url.strip().replaceFirst("/+$", "").replaceFirst("/chat/completions$", ""))
                .requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(key.strip()))
                .build();
    }

    List<Verdict> review(List<Turn> turns) throws IOException {
        // 整个场景只发一次。只提供评判需要的证据，工具路径答案和入参留在本地。
        var evidence = turns.stream().map(turn -> Map.of(
                "turn", turn.turn(), "question", turn.question(), "criteria", turn.criteria(),
                "toolResults", turn.calls().stream()
                        .map(call -> Map.of("name", call.name(), "result", call.result())).toList(),
                "answer", turn.answer())).toList();
        String input = json.writeValueAsString(Map.of("turns", evidence));
        var messages = List.of(Map.of("role", "system", "content", prompt),
                Map.of("role", "user", "content", input));
        JsonNode response = client.post().uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "messages", messages, "stream", false, "max_tokens", 1024,
                        "enable_thinking", false, "response_format", Map.of("type", "json_object")))
                .retrieve().body(JsonNode.class);
        if (response == null) throw new IllegalStateException("Judge 响应为空");
        JsonNode message = response.at("/choices/0/message");
        if (!message.path("reasoning_content").asText("").isBlank()
                || response.at("/usage/completion_tokens_details/reasoning_tokens").asInt() > 0) {
            throw new IllegalStateException("Judge 仍在输出思考内容，请检查模型配置");
        }
        JsonNode scores = json.readTree(message.path("content").asText("")).path("turns");
        if (!scores.isArray() || scores.size() != turns.size()) {
            throw new IllegalStateException("Judge 返回轮数不符");
        }
        List<Verdict> result = new ArrayList<>();
        for (int i = 0; i < scores.size(); i++) {
            JsonNode score = scores.get(i);
            if (!score.path("turn").isIntegralNumber() || score.path("turn").asInt() != i + 1
                    || !score.path("correct").isBoolean() || !score.path("hallucination").isBoolean()
                    || !score.path("reason").isTextual() || score.path("reason").asText().isBlank()
                    || score.path("correct").asBoolean() && score.path("hallucination").asBoolean()) {
                throw new IllegalStateException("Judge 第 " + (i + 1) + " 轮评分无效");
            }
            result.add(json.treeToValue(score, Verdict.class));
        }
        return result;
    }
}
