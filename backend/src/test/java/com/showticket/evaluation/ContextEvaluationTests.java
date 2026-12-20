package com.showticket.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.agent.ChatMemory;
import com.showticket.agent.ChatMemoryInterceptor;
import com.showticket.agent.TicketQueryTools;
import com.showticket.agent.VenueAgent;
import com.showticket.agent.VenueLookup;
import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import com.showticket.evaluation.ContextUsage.Call;
import com.showticket.rag.ShowEmbedding;
import com.showticket.service.impl.AgentTicketServiceImpl;
import com.showticket.service.impl.RecommendationServiceImpl;
import com.showticket.ticket.SpecialRefundService;
import com.showticket.ticket.SpecialRefundWorkflow;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.showticket.evaluation.EvaluationFiles.fingerprint;

@EnabledIfSystemProperty(named = "contextEval", matches = "C03")
@SpringBootTest(classes = ContextEvaluationTests.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.main.banner-mode=off", "logging.level.root=WARN"})
class ContextEvaluationTests {

    @Import({VenueAgent.class, VenueLookup.class, TicketQueryTools.class, AgentTicketServiceImpl.class,
            SpecialRefundService.class, SpecialRefundWorkflow.class, RecommendationServiceImpl.class,
            ShowEmbedding.class, AgentCatalog.class, AgentFixtures.class, ContextUsage.class})
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class Config {
        @Bean(destroyMethod = "close")
        SdkTracerProvider provider(ContextUsage usage) {
            return SdkTracerProvider.builder().addSpanProcessor(usage).build();
        }

        @Bean
        Tracer tracer(SdkTracerProvider provider) {
            return provider.get("show-ticket.context-evaluation");
        }
    }

    record Scenario(String id, String topic, List<AgentTurn> history, List<String> followUps) {}

    record Turn(String question, String answer, List<Call> calls) {}

    record Run(String mode, String model, int estimatedHistoryTokens, String summary, List<Turn> turns) {}

    @Autowired private ObjectMapper json;
    @Autowired private VenueAgent agent;
    @Autowired private AgentFixtures fixtures;
    @Autowired private Clock clock;
    @Autowired private ContextUsage usage;
    @Value("${showticket.ai.model}") private String model;
    @Value("${showticket.ai.base-url}") private String baseUrl;
    @Value("${showticket.ai.context.max-tokens:128000}") private int maxTokens;
    @Value("${showticket.ai.context.summary-tokens:4096}") private int summaryTokens;

    @Test
    void compareHistory() throws Exception {
        byte[] data = EvaluationFiles.read("context.json");
        Scenario scenario = json.readValue(data, Scenario[].class)[0];
        String runId = fingerprint(data, model, baseUrl, String.valueOf(maxTokens), String.valueOf(summaryTokens),
                fingerprint(EvaluationFiles.read("catalog.json")), fingerprint(EvaluationFiles.read("fixtures.json")),
                fingerprint(new ClassPathResource("VenueAgent.class", VenueAgent.class).getContentAsByteArray()),
                fingerprint(new ClassPathResource("ChatMemoryInterceptor.class", ChatMemoryInterceptor.class).getContentAsByteArray()));
        Path directory = Files.createDirectories(Path.of("target", "evaluation", "context", runId));
        System.out.println("评测结果 " + directory.toAbsolutePath());
        Path report = directory.resolve("summary-" + scenario.id() + ".csv");
        try {
            Run full = run(directory, scenario, "A");
            Run compressed = run(directory, scenario, "B");
            String csv = compare(full, compressed);
            Files.writeString(report, csv);
            System.out.print(csv);
        } catch (RuntimeException e) {
            Files.writeString(report, "scenario,status\n" + scenario.id() + ",invalid\n");
            throw e;
        }
    }

    private Run run(Path directory, Scenario scenario, String mode) throws IOException {
        Path file = directory.resolve(scenario.id() + "-" + mode + ".json");
        if (!Boolean.getBoolean("contextFresh") && Files.exists(file)) {
            System.out.println("复用已完成的 " + mode + " 组");
            return json.readValue(file.toFile(), Run.class);
        }

        fixtures.resetDrafts();
        AgentContext context = new AgentContext();
        context.getMessages().addAll(scenario.history());
        var estimator = new JTokkitTokenCountEstimator();
        int initial = scenario.history().stream().mapToInt(turn ->
                estimator.estimate(turn.getQuestion()) + estimator.estimate(turn.getAnswer()) + 8).sum();
        context.setTokenCount(initial);

        List<Turn> turns = new ArrayList<>();
        long id = scenario.history().getLast().getId();
        for (String question : scenario.followUps()) {
            // B 只在首次追问前触发正式的全量摘要流程，后续两边都保留新产生的问答。
            boolean compress = mode.equals("B") && turns.isEmpty();
            ChatMemory memory = new ChatMemory(context, question, maxTokens, compress ? 0 : 100, summaryTokens);
            memory.setToday(LocalDate.now(clock));
            System.out.printf("%s 组，第 %d 次追问%n", mode, turns.size() + 1);
            VenueAgent.Event last = agent.reply(question, memory, AgentFixtures.USER)
                    .doOnNext(memory::collect).blockLast(Duration.ofSeconds(35));
            if (last != null && "error".equals(last.name())) {
                throw new IllegalStateException(String.valueOf(((Map<?, ?>) last.data()).get("message")));
            }
            if (last == null || !"done".equals(last.name())) throw new IllegalStateException("对话未完成");

            AgentTurn answer = memory.finish();
            List<Call> calls = usage.calls(memory.getTraceId());
            long summaries = calls.stream().filter(c -> c.type().equals("summary")).count();
            if (summaries != (compress ? 1 : 0) || calls.size() == summaries) {
                throw new IllegalStateException("对话或摘要调用次数异常，请核对模型配置和用量记录");
            }
            answer.setId(++id);
            context.getMessages().add(answer);
            turns.add(new Turn(question, answer.getAnswer(), calls));
        }

        Run result = new Run(mode, model, initial, context.getSummary(), turns);
        json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), result);
        return result;
    }

    private String compare(Run full, Run compressed) {
        StringBuilder csv = new StringBuilder("mode,chat_input,chat_output,summary_input,summary_output,total,saving_rate\n");
        long baseline = 0;
        for (Run run : List.of(full, compressed)) {
            long chatInput = 0, chatOutput = 0, summaryInput = 0, summaryOutput = 0;
            for (Turn turn : run.turns()) {
                for (Call call : turn.calls()) {
                    if (call.type().equals("summary")) {
                        summaryInput += call.input();
                        summaryOutput += call.output();
                    } else {
                        chatInput += call.input();
                        chatOutput += call.output();
                    }
                }
            }
            long total = chatInput + chatOutput + summaryInput + summaryOutput;
            if (run == full) baseline = total;
            csv.append(String.format(Locale.ROOT, "%s,%d,%d,%d,%d,%d,%.6f%n", run.mode(), chatInput,
                    chatOutput, summaryInput, summaryOutput, total, 1.0 - (double) total / baseline));
        }
        return csv.toString();
    }
}
