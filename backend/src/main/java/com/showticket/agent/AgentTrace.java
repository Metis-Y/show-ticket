package com.showticket.agent;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

import java.util.function.Supplier;

/** 每次提问单独创建，通过 RunnableConfig 传给模型和工具，跨线程时显式指定父节点。 */
final class AgentTrace {

    static final String KEY = "ticketAgentTrace";

    private final Tracer tracer;
    private final String model;
    private final Span root;
    private final Context parent;

    AgentTrace(Tracer tracer, String model) {
        this.tracer = tracer;
        this.model = model;
        root = tracer.spanBuilder("agent.chat").setNoParent().startSpan();
        root.setAttribute("langfuse.observation.type", "agent");
        parent = Context.root().with(root);
    }

    String traceId() {
        return root.getSpanContext().isSampled() ? root.getSpanContext().getTraceId() : null;
    }

    Span child(String name, String type) {
        return tracer.spanBuilder(name).setParent(parent)
                .setAttribute("langfuse.observation.type", type).startSpan();
    }

    void onEvent(VenueAgent.Event event) {
        // VenueAgent 会把异常转换成 SSE 错误事件，此时流本身可能正常结束。
        if ("error".equals(event.name())) {
            root.setStatus(StatusCode.ERROR);
        }
    }

    void finish(SignalType signal) {
        finish(root, signal);
    }

    Flux<ChatResponse> generation(String name, Supplier<Flux<ChatResponse>> call) {
        return Flux.defer(() -> {
            Span span = child(name, "generation");
            span.setAttribute("gen_ai.request.model", model);
            return Flux.defer(call)
                    .doOnNext(chunk -> recordUsage(span, chunk.getMetadata().getUsage()))
                    .doFinally(signal -> finish(span, signal));
        });
    }

    // 流式响应可能多次返回累计用量。每次推理只保留最后一次有效值。
    private void recordUsage(Span span, Usage usage) {
        if (usage == null || usage.getPromptTokens() == null || usage.getPromptTokens() <= 0) {
            return;
        }
        span.setAttribute("gen_ai.usage.input_tokens", usage.getPromptTokens().longValue());
        if (usage.getCompletionTokens() != null) {
            span.setAttribute("gen_ai.usage.output_tokens", usage.getCompletionTokens().longValue());
        }
    }

    private void finish(Span span, SignalType signal) {
        if (signal == SignalType.ON_ERROR) {
            span.setStatus(StatusCode.ERROR);
        } else if (signal == SignalType.CANCEL) {
            span.setAttribute("langfuse.observation.metadata.cancelled", true);
        }
        span.end();
    }
}
