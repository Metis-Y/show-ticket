package com.showticket.config;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Slf4j
@Configuration
@ConditionalOnProperty(name = "showticket.langfuse.enabled", havingValue = "true")
public class LangfuseConfig {

    @Bean(destroyMethod = "close")
    public SdkTracerProvider agentTracerProvider(
            @Value("${showticket.langfuse.base-url:}") String baseUrl,
            @Value("${showticket.langfuse.project-id:}") String projectId,
            @Value("${showticket.langfuse.secret-key:}") String secretKey) {
        if (baseUrl.isBlank() || projectId.isBlank() || secretKey.isBlank()) {
            log.warn("Langfuse 配置不完整，已关闭助手追踪");
            return SdkTracerProvider.builder().setSampler(Sampler.alwaysOff()).build();
        }

        String endpoint = baseUrl.strip().replaceFirst("/+$", "") + "/api/public/otel/v1/traces";
        var exporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("Authorization", "Bearer " + secretKey.strip())
                .addHeader("langfuse-project-id", projectId.strip())
                .addHeader("x-langfuse-ingestion-version", "4")
                .setTimeout(Duration.ofSeconds(5))
                .build();

        // 后台批量上报，SSE 不等待 Langfuse 响应。
        var resource = Resource.create(Attributes.of(AttributeKey.stringKey("service.name"), "show-ticket"));
        return SdkTracerProvider.builder()
                .setResource(resource)
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build())
                .build();
    }

    @Bean
    public Tracer agentTracer(SdkTracerProvider agentTracerProvider) {
        return agentTracerProvider.get("show-ticket.agent");
    }
}
