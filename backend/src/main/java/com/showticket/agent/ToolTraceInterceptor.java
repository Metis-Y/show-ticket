package com.showticket.agent;

import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallResponse;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolInterceptor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.function.Consumer;

public class ToolTraceInterceptor extends ToolInterceptor {

    private final ObjectMapper json;
    private final List<String> names;

    public ToolTraceInterceptor(ObjectMapper json, List<ToolCallback> tools) {
        this.json = json;
        names = tools.stream().map(tool -> tool.getToolDefinition().name()).toList();
    }

    @Override
    public String getName() {
        return "ticketToolTrace";
    }

    @Override
    public ToolCallResponse interceptToolCall(ToolCallRequest request, ToolCallHandler handler) {
        AgentTrace trace = (AgentTrace) request.getContext().get(AgentTrace.KEY);
        String name = names.contains(request.getToolName()) ? request.getToolName() : "unknown-tool";
        Span span = trace.child(name, "tool");
        // 工具各自在自己的执行线程上设置当前 Span，结束后恢复原上下文。
        try (Scope ignored = span.makeCurrent()) {
            ChatMemory memory = (ChatMemory) request.getContext().get(ChatMemoryInterceptor.MEMORY_KEY);
            Consumer<ToolCallResponse> onFinish = null;
            if (memory != null && memory.getToolListener() != null) {
                onFinish = memory.getToolListener().start(request);
            }
            ToolCallResponse response = handler.call(request);
            if (onFinish != null) onFinish.accept(response);
            if (response.isError()) {
                span.setStatus(StatusCode.ERROR);
            } else if (span.isRecording()) {
                recordResult(span, response.getResult());
            }
            return response;
        } catch (RuntimeException e) {
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
        }
    }

    // 只上报业务结果和数量，避免上传订单、申请理由、工具参数和原始响应。
    private void recordResult(Span span, String result) {
        if (result == null) return;
        try {
            JsonNode node = json.readTree(result);
            if (node.has("success")) {
                span.setAttribute("langfuse.observation.metadata.success", node.path("success").asBoolean());
            }
            JsonNode data = node.has("data") ? node.path("data") : node;
            for (String field : List.of("shows", "orders", "venues", "cases")) {
                if (data.path(field).isArray()) {
                    span.setAttribute("langfuse.observation.metadata.count", data.path(field).size());
                }
            }
        } catch (JsonProcessingException ignored) {
            // 无法解析时仍保留耗时，不影响业务返回。
        }
    }
}
