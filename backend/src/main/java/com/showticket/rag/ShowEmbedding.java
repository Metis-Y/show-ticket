package com.showticket.rag;

import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

@Component
public class ShowEmbedding {

    private final OpenAiEmbeddingModel model;

    public ShowEmbedding(@Value("${showticket.rag.base-url}") String baseUrl,
                         @Value("${showticket.rag.api-key:}") String key,
                         @Value("${showticket.rag.model}") String modelName) {
        // 未配置向量服务时，普通场馆、订单及纯条件查询照常可用。
        if (key.isBlank()) {
            model = null;
            return;
        }

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(baseUrl.replaceFirst("/+$", ""))
                .apiKey(key.strip())
                .embeddingsPath("/embeddings")
                .restClientBuilder(RestClient.builder().requestFactory(factory))
                .build();
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder().model(modelName).build();
        model = new OpenAiEmbeddingModel(api, MetadataMode.NONE, options,
                RetryTemplate.builder().maxAttempts(1).build());
    }

    public boolean isConfigured() {
        return model != null;
    }

    public List<float[]> embed(List<String> texts) {
        if (model == null) {
            throw new IllegalStateException("未配置 Embedding API Key");
        }

        List<float[]> vectors = model.embed(texts);
        if (vectors.size() != texts.size()) {
            throw new IllegalStateException("向量数量与输入文本数量不一致");
        }
        return vectors;
    }
}
