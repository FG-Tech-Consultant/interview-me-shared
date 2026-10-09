package com.interviewme.aichat.springai.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.model.HttpTimeouts;
import com.interviewme.aichat.springai.model.NoRetry;
import com.interviewme.aichat.springai.model.ProviderModelFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spec 053 S-011 (C5) — the platform embedding model, selected by the same conditions as
 * main's hand-rolled clients:
 * <ul>
 *   <li>OpenAI when {@code ai.embedding.provider != ollama} and {@code ai.openai.api-key} is
 *       set: {@code OpenAiEmbeddingModel} with {@code dimensions = ai.embedding.dimension}
 *       (768, the {@code vector(768)} columns; parity rule 7, same as main since C-008);</li>
 *   <li>otherwise Ollama when {@code ai.ollama.base-url} is set: {@code OllamaEmbeddingModel}
 *       ({@code keep_alive 10m}, as main sent).</li>
 * </ul>
 * Bean order matters: the conditions are evaluated top to bottom in this class. Bean names
 * carry a {@code springAi} prefix because {@code QueryRoutingConfig} (LangChain4j, removed by
 * S-WP-RAG) still owns the name {@code ollamaEmbeddingModel}.
 *
 * <p>{@link EmbeddingClient} (the stable port {@code RagService}, {@code MatchingService},
 * {@code RagasEvaluator} and friends consume) is a raw passthrough over the chosen model,
 * present exactly when a model is.
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class EmbeddingModelConfig {

    @Bean
    @ConditionalOnExpression("'${ai.embedding.provider:}' != 'ollama' and '${ai.openai.api-key:}' != ''")
    public EmbeddingModel springAiOpenAiEmbeddingModel(AiProperties ai) {
        log.info("Spring AI OpenAiEmbeddingModel model={} dimensions={}",
                ai.getOpenai().getEmbeddingModel(), ai.getEmbedding().getDimension());
        return new OpenAiEmbeddingModel(
                ProviderModelFactory.openAiApi(ai.getOpenai().getBaseUrl(), ai.getOpenai().getApiKey(),
                        HttpTimeouts.restClientBuilder()),
                MetadataMode.EMBED,
                OpenAiEmbeddingOptions.builder()
                        .model(ai.getOpenai().getEmbeddingModel())
                        .dimensions(ai.getEmbedding().getDimension())
                        .build(),
                NoRetry.TEMPLATE);
    }

    @Bean
    @ConditionalOnExpression("'${ai.ollama.base-url:}' != ''")
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel springAiOllamaEmbeddingModel(AiProperties ai) {
        log.info("Spring AI OllamaEmbeddingModel base-url={} model={}",
                ai.getOllama().getBaseUrl(), ai.getOllama().getEmbeddingModel());
        return OllamaEmbeddingModel.builder()
                .ollamaApi(OllamaApi.builder()
                        .baseUrl(ai.getOllama().getBaseUrl())
                        .restClientBuilder(HttpTimeouts.restClientBuilder())
                        .build())
                .defaultOptions(OllamaEmbeddingOptions.builder()
                        .model(ai.getOllama().getEmbeddingModel())
                        .keepAlive("10m")
                        .build())
                .build();
    }

    @Bean
    @ConditionalOnBean(EmbeddingModel.class)
    public EmbeddingClient embeddingClient(EmbeddingModel embeddingModel) {
        return new EmbeddingClientPortAdapter(embeddingModel);
    }
}
