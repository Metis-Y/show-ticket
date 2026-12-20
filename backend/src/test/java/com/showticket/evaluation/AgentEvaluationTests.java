package com.showticket.evaluation;

import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.agent.ChatMemory;
import com.showticket.agent.TicketQueryTools;
import com.showticket.agent.VenueAgent;
import com.showticket.agent.VenueLookup;
import com.showticket.config.LangfuseConfig;
import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import com.showticket.evaluation.AgentReport.Call;
import com.showticket.evaluation.AgentReport.Row;
import com.showticket.evaluation.AgentReport.Turn;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.service.impl.AgentTicketServiceImpl;
import com.showticket.service.impl.RecommendationServiceImpl;
import com.showticket.ticket.SpecialRefundService;
import com.showticket.ticket.SpecialRefundWorkflow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.showticket.evaluation.EvaluationFiles.fingerprint;
import static org.junit.jupiter.api.Assertions.assertEquals;

// 显式指定 -DagentEval 才调用真实模型。只加载工具、工作流和快照，不启动交易系统。
@EnabledIfSystemProperty(named = "agentEval", matches = "dev|test|all|A[0-9]{2}")
@SpringBootTest(classes = AgentEvaluationTests.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.main.banner-mode=off", "logging.level.root=WARN"})
class AgentEvaluationTests {

    @Import({VenueAgent.class, VenueLookup.class, TicketQueryTools.class, AgentTicketServiceImpl.class,
            SpecialRefundService.class, SpecialRefundWorkflow.class, RecommendationServiceImpl.class,
            ShowEmbedding.class, AgentCatalog.class, AgentFixtures.class, JudgeClient.class, LangfuseConfig.class})
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class Config {}

    record Question(String question, List<List<String>> allowedToolPaths, JsonNode keyArgs, String criteria) {}

    record Scenario(String id, String split, String category, String index, List<Question> turns) {}

    private static class ToolRun {
        String name;
        String arguments;
        volatile ToolCallResponse response;
    }

    @Autowired private ObjectMapper json;
    @Autowired private Environment env;
    @Autowired private Clock clock;
    @Autowired private VenueAgent agent;
    @Autowired private AgentCatalog catalog;
    @Autowired private AgentFixtures fixtures;
    @Autowired private ShowEmbedding embedding;
    @Autowired private ChromaShowStore store;
    @Autowired private JudgeClient judge;

    @Test
    void evaluate() throws Exception {
        String scope = System.getProperty("agentEval");
        byte[] data = EvaluationFiles.read("agent.json");
        List<Scenario> scenarios = Arrays.stream(json.readValue(data, Scenario[].class))
                .filter(s -> scope.equals("all") || scope.equals(s.split()) || scope.equals(s.id())).toList();
        if (scenarios.isEmpty()) throw new IllegalArgumentException("未找到场景 " + scope);

        AgentReport report = createReport(data);
        List<Row> rows = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            Row row = report.load(scenario.id());
            if (row == null || row.turns().size() != scenario.turns().size()) {
                row = runAgent(scenario);
                report.save(row);
            }
            if (row.turns().size() == scenario.turns().size() && row.verdicts().isEmpty()) {
                row = grade(row);
                report.save(row);
            }
            rows.add(row);
            System.out.println(row.id() + " " + (row.error() == null ? "已完成" : row.error()));
        }
        report.summarize(scope, rows);
        assertEquals(0, rows.stream().filter(row -> row.error() != null).count(), "有失败场景，请检查对应 JSON 后续跑");
    }

    private AgentReport createReport(byte[] data) throws Exception {
        for (String field : List.of("model", "api-key", "base-url")) {
            if (env.getProperty("showticket.ai." + field, "").isBlank()) {
                throw new IllegalArgumentException("请先配置 showticket.ai." + field);
            }
        }
        String model = env.getRequiredProperty("showticket.ai.model");
        String threshold = env.getProperty("showticket.rag.min-score", "0.40");
        // 系统提示词随 VenueAgent 编译，修改后自动切换结果目录。
        byte[] agentClass = new ClassPathResource("VenueAgent.class", VenueAgent.class).getContentAsByteArray();
        String runId = fingerprint(data, catalog.indexId, fingerprint(EvaluationFiles.read("fixtures.json")),
                fingerprint(agentClass), model, judge.model, judge.prompt, threshold,
                env.getProperty("showticket.ai.base-url"), env.getProperty("showticket.judge.base-url"),
                env.getProperty("showticket.rag.chroma-url"));
        Path directory = Path.of("target", "evaluation", "agent", runId);
        AgentReport report = new AgentReport(directory, json);
        json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("run.json").toFile(),
                Map.of("snapshot", LocalDateTime.now(clock).toString(), "zoneId", clock.getZone().getId(),
                        "indexId", catalog.indexId, "agent", model, "judge", judge.model,
                        "judgeThinking", false, "embedding", env.getRequiredProperty("showticket.rag.model"),
                        "minScore", threshold));
        return report;
    }

    private Row runAgent(Scenario scenario) {
        AgentContext context = new AgentContext();
        fixtures.resetDrafts();
        List<Turn> turns = new ArrayList<>();
        String error = null;
        try {
            catalog.prepare(scenario.index(), store, embedding);
            for (Question question : scenario.turns()) {
                turns.add(ask(question, context, turns.size() + 1));
            }
        } catch (RuntimeException e) {
            error = "Agent 第 " + (turns.size() + 1) + " 轮 " + errorType(e);
        }
        return new Row(scenario.id(), scenario.split(), scenario.category(), scenario.turns().size(),
                turns, List.of(), error);
    }

    private Turn ask(Question question, AgentContext context, int number) {
        ChatMemory memory = new ChatMemory(context, question.question(),
                env.getProperty("showticket.ai.context.max-tokens", Integer.class, 128000),
                env.getProperty("showticket.ai.context.compress-percent", Integer.class, 80),
                env.getProperty("showticket.ai.context.summary-tokens", Integer.class, 4096));
        memory.setToday(LocalDate.now(clock));
        // 并行工具可能先调用后返回，按进入拦截器的顺序记录。
        List<ToolRun> runs = new CopyOnWriteArrayList<>();
        memory.setToolListener(request -> {
            ToolRun run = new ToolRun();
            run.name = request.getToolName();
            run.arguments = request.getArguments();
            runs.add(run);
            return response -> run.response = response;
        });

        // 对话只接收本轮问题。判分依据、预期路径和参数都留在评测侧。
        VenueAgent.Event last = agent.reply(question.question(), memory, AgentFixtures.USER)
                .doOnNext(memory::collect).blockLast(Duration.ofSeconds(35));
        if (last != null && "error".equals(last.name())) {
            throw new IllegalStateException(String.valueOf(((Map<?, ?>) last.data()).get("message")));
        }
        if (last == null || !"done".equals(last.name())) throw new IllegalStateException("对话未正常结束");
        List<Call> calls = new ArrayList<>();
        for (ToolRun run : runs) {
            if (run.response == null || run.response.isError()) throw new IllegalStateException("工具执行失败 " + run.name);
            calls.add(new Call(run.name, parse(run.arguments), parse(run.response.getResult())));
        }
        AgentTurn answer = memory.finish();
        answer.setId((long) number);
        context.getMessages().add(answer);
        List<String> path = calls.stream().map(Call::name).toList();
        return new Turn(number, question.question(), question.criteria(), question.allowedToolPaths(),
                question.keyArgs(), calls, path, question.allowedToolPaths().contains(path),
                answer.getAnswer(), memory.getTraceId());
    }

    private JsonNode parse(String value) {
        try {
            return json.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("工具数据不是 JSON");
        }
    }

    private Row grade(Row row) {
        try {
            var scores = judge.review(row.turns());
            return new Row(row.id(), row.split(), row.category(), row.expectedTurns(), row.turns(), scores, null);
        } catch (IOException | RuntimeException e) {
            return new Row(row.id(), row.split(), row.category(), row.expectedTurns(), row.turns(),
                    List.of(), "Judge " + errorType(e));
        }
    }

    private String errorType(Exception e) {
        if (e instanceof RestClientResponseException http) return "HTTP " + http.getStatusCode().value();
        if (e instanceof IllegalStateException) return e.getMessage();
        return e.getClass().getSimpleName();
    }
}
