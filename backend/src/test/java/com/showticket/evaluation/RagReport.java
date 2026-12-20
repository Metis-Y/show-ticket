package com.showticket.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

class RagReport {

    record Score(List<Long> top5, double recallAt5, double reciprocalRank, double elapsedMs) {

        static Score calculate(List<Long> ranking, List<Long> relevant, long nanos) {
            List<Long> top = ranking.stream().distinct().limit(5).toList();
            int hits = 0;
            double rr = 0;
            for (int i = 0; i < top.size(); i++) {
                if (relevant.contains(top.get(i))) {
                    if (hits == 0) rr = 1.0 / (i + 1);
                    hits++;
                }
            }
            return new Score(top, (double) hits / relevant.size(), rr, nanos / 1_000_000.0);
        }
    }

    record Row(String id, String split, String group, String question, List<Long> relevantIds,
               int candidateCount, List<Long> retrieved, Score vector, Score reranked, String error) {}

    private final Path directory;
    private final ObjectMapper json;
    private final ObjectWriter writer;

    RagReport(Path directory, ObjectMapper json) throws IOException {
        this.directory = Files.createDirectories(directory);
        this.json = json;
        this.writer = json.writerWithDefaultPrettyPrinter();
        System.out.println("评测结果 " + directory.toAbsolutePath());
    }

    Row completed(String id) throws IOException {
        Path path = directory.resolve(id + ".json");
        if (Boolean.getBoolean("ragFresh") || !Files.exists(path)) return null;
        Row row = json.readValue(path.toFile(), Row.class);
        return row.error() == null ? row : null;
    }

    void save(Row row) throws IOException {
        Path file = directory.resolve(row.id() + ".json");
        Path tmp = directory.resolve(row.id() + ".tmp");
        writer.writeValue(tmp.toFile(), row);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    void summarize(String scope, List<Row> rows) throws IOException {
        StringBuilder csv = new StringBuilder("scope,group,method,total,valid,failed,recall_at_5,mrr_at_5,avg_ms\n");
        for (String group : List.of("all", "content", "rules")) {
            List<Row> selected = rows.stream()
                    .filter(row -> group.equals("all") || group.equals(row.group())).toList();
            if (selected.isEmpty()) continue;

            // 只比较两条路径均成功的题目。正常的空召回参与平均，接口异常单列。
            List<Row> valid = selected.stream().filter(row -> row.error() == null).toList();
            append(csv, scope, group, "vector", selected.size(), valid.stream().map(Row::vector).toList());
            append(csv, scope, group, "reranked", selected.size(), valid.stream().map(Row::reranked).toList());
        }
        Files.writeString(directory.resolve("summary-" + scope + ".csv"), csv);
        System.out.print(csv);
    }

    private void append(StringBuilder csv, String scope, String group, String method, int total, List<Score> scores) {
        csv.append(String.format(Locale.ROOT, "%s,%s,%s,%d,%d,%d,", scope, group, method,
                total, scores.size(), total - scores.size()));
        if (scores.isEmpty()) {
            csv.append(",,\n");
            return;
        }
        double recall = scores.stream().mapToDouble(Score::recallAt5).average().orElseThrow();
        double mrr = scores.stream().mapToDouble(Score::reciprocalRank).average().orElseThrow();
        double time = scores.stream().mapToDouble(Score::elapsedMs).average().orElseThrow();
        csv.append(String.format(Locale.ROOT, "%.6f,%.6f,%.2f%n", recall, mrr, time));
    }
}
