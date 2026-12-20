package com.showticket.evaluation;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 复用 AgentTrace 记录的模型用量，只在本地收集本次评测的推理。 */
class ContextUsage implements SpanProcessor {

    record Call(String type, long input, long output) {}

    private final List<ReadableSpan> generations = new CopyOnWriteArrayList<>();

    @Override
    public boolean isStartRequired() {
        return true;
    }

    @Override
    public void onStart(Context parent, ReadWriteSpan span) {
        // 开始时就登记，避免漏掉没有返回 usage 的推理。
        if ("chat".equals(span.getName()) || "summary".equals(span.getName())) {
            generations.add(span);
        }
    }

    @Override
    public boolean isEndRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {}

    List<Call> calls(String traceId) {
        List<Call> calls = new ArrayList<>();
        for (ReadableSpan span : generations) {
            if (!span.getSpanContext().getTraceId().equals(traceId)) continue;
            Long input = span.getAttribute(AttributeKey.longKey("gen_ai.usage.input_tokens"));
            Long output = span.getAttribute(AttributeKey.longKey("gen_ai.usage.output_tokens"));
            if (input == null || output == null) {
                throw new IllegalStateException(span.getName() + " 缺少模型回传的 Token 用量");
            }
            calls.add(new Call(span.getName(), input, output));
        }
        return calls;
    }
}
