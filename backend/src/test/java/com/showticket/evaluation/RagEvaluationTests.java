package com.showticket.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.RecommendRequest;
import com.showticket.dto.ShowQuery;
import com.showticket.evaluation.RagReport.Row;
import com.showticket.evaluation.RagReport.Score;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.showticket.evaluation.EvaluationFiles.fingerprint;
import static org.junit.jupiter.api.Assertions.assertEquals;

// 只有显式指定 -DragEval 才允许访问真实向量服务和重排序服务。
@EnabledIfSystemProperty(named = "ragEval", matches = "dev|test|all|R[0-9]{2}")
@SpringBootTest(classes = RagEvaluationTests.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.main.banner-mode=off", "logging.level.root=WARN"})
class RagEvaluationTests {

    @Import({ShowEmbedding.class, ChromaShowStore.class, RerankClient.class})
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class Config {}

    record Question(String id, String split, String question, RecommendRequest request,
                    List<Long> relevantIds, int candidateCount, String rationale) {
        boolean special() {
            return Boolean.TRUE.equals(request.getSearchSpecialRules());
        }

        String group() {
            return special() ? "rules" : "content";
        }
    }

    @Autowired private ObjectMapper json;
    @Autowired private Environment env;
    @Autowired private ShowEmbedding embedding;
    @Autowired private ChromaShowStore store;
    @Autowired private RerankClient reranker;

    @Test
    void compareTopFive() throws Exception {
        String scope = System.getProperty("ragEval");
        byte[] catalog = EvaluationFiles.read("catalog.json");
        byte[] cases = EvaluationFiles.read("rag.json");
        RagSnapshot snapshot = json.readValue(catalog, RagSnapshot.class);
        List<Question> questions = List.of(json.readValue(cases, Question[].class)).stream()
                .filter(q -> scope.equals("all") || scope.equals(q.split()) || scope.equals(q.id()))
                .toList();
        if (questions.isEmpty()) throw new IllegalArgumentException("未找到题目 " + scope);

        // 快照或向量服务变化时隔离索引。改阈值、题库或重排模型只需重跑查询。
        String model = env.getRequiredProperty("showticket.rag.model");
        String rerankModel = env.getRequiredProperty("showticket.rerank.model");
        String threshold = env.getProperty("showticket.rag.min-score", "0.40");
        String indexId = fingerprint(catalog, model, env.getProperty("showticket.rag.base-url"));
        String runId = fingerprint(cases, indexId, threshold, rerankModel,
                env.getProperty("showticket.rerank.base-url"), env.getProperty("showticket.rag.chroma-url"));
        Path output = Path.of("target", "evaluation", "rag", runId);
        RagReport report = new RagReport(output, json);
        json.writerWithDefaultPrettyPrinter().writeValue(output.resolve("run.json").toFile(),
                Map.of("snapshot", snapshot.asOf(), "zoneId", snapshot.zoneId(), "indexId", indexId,
                        "embedding", model, "reranker", rerankModel, "minScore", threshold));

        Set<String> indexed = new HashSet<>();
        List<Row> rows = new ArrayList<>();
        for (Question q : questions) {
            Row cached = report.completed(q.id());
            if (cached != null) {
                System.out.println(q.id() + " 复用已完成结果");
                rows.add(cached);
                continue;
            }

            Map<Long, String> docs = candidates(snapshot, q);
            String collection = "eval_" + q.group() + "_" + indexId;
            if (indexed.add(collection)) {
                if (!embedding.isConfigured()) throw new IllegalStateException("未配置 Embedding API Key");
                // 每类索引覆盖整份在售快照，单题和批量运行使用同一检索空间。
                RagSnapshot.index(collection, snapshot.candidates(new ShowQuery(), q.special()), store, embedding);
            }

            Row row = evaluate(q, docs, collection);
            report.save(row);
            rows.add(row);
            System.out.println(q.id() + " " + (row.error() == null ? "完成" : row.error()));
        }
        report.summarize(scope, rows);
        long failed = rows.stream().filter(row -> row.error() != null).count();
        assertEquals(0, failed, "部分题目执行异常，检查逐题 JSON 后重跑同一命令");
    }

    private Map<Long, String> candidates(RagSnapshot snapshot, Question q) {
        ShowQuery filter = q.request().toQuery();
        String error = filter.validate();
        if (error != null) throw new IllegalArgumentException(q.id() + " " + error);
        Map<Long, String> docs = snapshot.candidates(filter, q.special());
        assertEquals(q.candidateCount(), docs.size(), q.id() + " 结构化候选数量不符");
        if (q.relevantIds().isEmpty() || !docs.keySet().containsAll(q.relevantIds())
                || q.relevantIds().size() != new HashSet<>(q.relevantIds()).size()) {
            throw new IllegalArgumentException(q.id() + " 相关场次为空、重复或超出候选范围");
        }
        return docs;
    }

    private Row evaluate(Question q, Map<Long, String> docs, String collection) {
        String query = q.request().getSemanticQuery();
        List<Long> retrieved = List.of();
        Score vector = null;
        Score reranked = null;
        String stage = "embedding";
        String error = null;
        try {
            List<Long> ids = new ArrayList<>(docs.keySet());
            long start = System.nanoTime();
            float[] queryVector = embedding.embed(List.of(query)).getFirst();
            stage = "chroma";
            retrieved = store.search(collection, ids, queryVector).stream().distinct().limit(10).toList();
            long searchTime = System.nanoTime() - start;
            vector = Score.calculate(retrieved, q.relevantIds(), searchTime);

            stage = "rerank";
            long rerankStart = System.nanoTime();
            List<Long> reordered = reranker.topFive(query, retrieved, docs);
            long rerankTime = System.nanoTime() - rerankStart;
            reranked = Score.calculate(reordered, q.relevantIds(), searchTime + rerankTime);
        } catch (RuntimeException e) {
            // 不把请求头或接口原始响应写入报告。
            error = stage + " " + e.getClass().getSimpleName();
            if (e instanceof RestClientResponseException http) error += " HTTP " + http.getStatusCode().value();
        }
        return new Row(q.id(), q.split(), q.group(), q.question(), q.relevantIds(), docs.size(),
                retrieved, vector, reranked, error);
    }

}
