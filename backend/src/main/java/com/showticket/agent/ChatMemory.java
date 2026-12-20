package com.showticket.agent;

import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallResponse;
import com.showticket.config.BusinessTime;
import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import lombok.Getter;
import lombok.Setter;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.Consumer;

/** 每次用户发言单独创建，只在本次请求内收集回复和用量。 */
@Getter
public class ChatMemory {

    private static final JTokkitTokenCountEstimator ESTIMATOR = new JTokkitTokenCountEstimator();

    private final AgentContext context;
    private final int maxTokens;
    private final int threshold;
    private final int summaryTokens;

    private final AgentTurn turn = new AgentTurn();
    private final StringBuilder answer = new StringBuilder();
    private VenueLookup.Result venues;
    private int calibratedTokens;
    // 供评测程序关联评分，随本次请求结束，不写入对话历史。
    @Setter
    private String traceId;
    @Setter
    private LocalDate today = LocalDate.now(BusinessTime.BEIJING);

    // 只有隔离评测设置监听器，正常请求不收集工具入参和原始结果。
    @Setter
    private ToolListener toolListener;

    public interface ToolListener {
        Consumer<ToolCallResponse> start(ToolCallRequest request);
    }

    public ChatMemory(AgentContext context, String question, int maxTokens, int percent, int summaryTokens) {
        this.context = context;
        this.maxTokens = maxTokens;
        this.threshold = maxTokens * percent / 100;
        this.summaryTokens = summaryTokens;
        turn.setQuestion(question);
    }

    static int count(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return ESTIMATOR.estimate(text);
    }

    // 以最后一次推理为准。系统提示、工具定义、工具调用和返回值都不写入历史。
    void calibrate(Usage usage, int temporaryTokens) {
        if (usage == null || usage.getPromptTokens() == null || usage.getPromptTokens() <= 0) {
            return;
        }
        int retained = usage.getPromptTokens() - temporaryTokens;
        if (retained > 0 && usage.getCompletionTokens() != null && usage.getCompletionTokens() > 0) {
            calibratedTokens = retained + usage.getCompletionTokens();
        }
    }

    void resetUsage() {
        calibratedTokens = 0;
    }

    public void collect(VenueAgent.Event event) {
        switch (event.name()) {
            case "start" -> turn.setMode((String) ((Map<?, ?>) event.data()).get("mode"));
            case "message_delta" -> answer.append(((Map<?, ?>) event.data()).get("text"));
            case "venue_cards" -> venues = (VenueLookup.Result) event.data();
            default -> { }
        }
    }

    public AgentTurn finish() {
        if (answer.toString().isBlank()) {
            throw new IllegalStateException("模型未返回完整回答");
        }
        turn.setAnswer(answer.toString());

        if (venues != null) {
            context.setVenueId(null);
            context.setVenueName(null);
            if ("FOUND".equals(venues.status())) {
                VenueLookup.Card venue = venues.venues().getFirst();
                context.setVenueId(Long.valueOf(venue.id()));
                context.setVenueName(venue.name());
            }
        }

        // 没收到用量时保留估算。输出后不触发摘要。
        if (calibratedTokens > 0) {
            context.setTokenCount(calibratedTokens);
        } else {
            int added = count(turn.getQuestion()) + count(turn.getAnswer()) + 8;
            context.setTokenCount(context.getTokenCount() + added);
        }
        return turn;
    }
}
