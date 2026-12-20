package com.showticket.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.evaluation.JudgeClient.Verdict;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;

class AgentReport {

    record Call(String name, JsonNode arguments, JsonNode result) {}

    record Turn(int turn, String question, String criteria, List<List<String>> allowedToolPaths,
                JsonNode keyArgs, List<Call> calls, List<String> actualToolPath, boolean toolPathCorrect,
                String answer, String traceId) {}

    record Row(String id, String split, String category, int expectedTurns, List<Turn> turns,
               List<Verdict> verdicts, String error) {}

    private final Path directory;
    private final ObjectMapper json;

    AgentReport(Path directory, ObjectMapper json) throws IOException {
        this.directory = Files.createDirectories(directory);
        this.json = json;
        System.out.println("评测结果 " + directory.toAbsolutePath());
    }

    Row load(String id) throws IOException {
        Path file = directory.resolve(id + ".json");
        if (Boolean.getBoolean("agentFresh") || !Files.exists(file)) return null;
        return json.readValue(file.toFile(), Row.class);
    }

    void save(Row row) throws IOException {
        Path tmp = directory.resolve(row.id() + ".tmp");
        json.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), row);
        Files.move(tmp, directory.resolve(row.id() + ".json"), StandardCopyOption.REPLACE_EXISTING);
    }

    void summarize(String scope, List<Row> rows) throws IOException {
        StringBuilder csv = new StringBuilder("scope,category,scenarios,failed_scenarios,total_turns,"
                + "agent_valid,agent_failed,tool_path_accuracy,judge_valid,judge_failed,answer_correctness,hallucination_rate\n");
        append(csv, scope, "all", rows);
        for (String category : rows.stream().map(Row::category).distinct().toList()) {
            append(csv, scope, category, rows.stream().filter(r -> category.equals(r.category())).toList());
        }
        Files.writeString(directory.resolve("summary-" + scope + ".csv"), csv);
        System.out.print(csv);
    }

    private void append(StringBuilder csv, String scope, String category, List<Row> rows) {
        int total = rows.stream().mapToInt(Row::expectedTurns).sum();
        long failed = rows.stream().filter(row -> row.error() != null).count();
        List<Turn> turns = rows.stream().flatMap(row -> row.turns().stream()).toList();
        List<Verdict> scores = rows.stream().flatMap(row -> row.verdicts().stream()).toList();

        // Judge 故障不影响已经记录的工具路径。没有生成完整场景时不请求 Judge。
        int submitted = rows.stream().filter(row -> row.turns().size() == row.expectedTurns())
                .mapToInt(Row::expectedTurns).sum();
        csv.append(String.join(",", scope, category, String.valueOf(rows.size()), String.valueOf(failed),
                String.valueOf(total), String.valueOf(turns.size()), String.valueOf(total - turns.size()),
                rate(turns.stream().filter(Turn::toolPathCorrect).count(), turns.size()),
                String.valueOf(scores.size()), String.valueOf(submitted - scores.size()),
                rate(scores.stream().filter(Verdict::correct).count(), scores.size()),
                rate(scores.stream().filter(Verdict::hallucination).count(), scores.size()))).append('\n');
    }

    private String rate(long hits, int total) {
        return total == 0 ? "" : String.format(Locale.ROOT, "%.6f", (double) hits / total);
    }
}
