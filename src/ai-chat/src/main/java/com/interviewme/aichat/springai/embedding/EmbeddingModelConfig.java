package com.interviewme.aichat.springai.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.model.HttpTimeouts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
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
 *       set;</li>
 *   <li>otherwise Ollama when {@code ai.ollama.base-url} is set.</li>
 * </ul>
 * Both are a {@link WireCompatibleEmbeddingModel}: the Spring AI {@code EmbeddingModel}
 * contract with {@code c40dbcf}'s exact request bodies (the stock {@code OpenAiEmbeddingModel}
 * / {@code OllamaEmbeddingModel} always send {@code input} as an array; see that class).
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
        log.info("Spring AI EmbeddingModel (OpenAI wire) model={}", ai.getOpenai().getEmbeddingModel());
        return WireCompatibleEmbeddingModel.openAi(ai.getOpenai().getBaseUrl(), ai.getOpenai().getApiKey(),
                ai.getOpenai().getEmbeddingModel(), HttpTimeouts.restClientBuilder());
    }

    @Bean
    @ConditionalOnExpression("'${ai.ollama.base-url:}' != ''")
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel springAiOllamaEmbeddingModel(AiProperties ai) {
        log.info("Spring AI EmbeddingModel (Ollama wire) base-url={} model={}",
                ai.getOllama().getBaseUrl(), ai.getOllama().getEmbeddingModel());
        return WireCompatibleEmbeddingModel.ollama(ai.getOllama().getBaseUrl(), ai.getOllama().getEmbeddingModel(),
                HttpTimeouts.restClientBuilder());
    }

    @Bean
    @ConditionalOnBean(EmbeddingModel.class)
    public EmbeddingClient embeddingClient(EmbeddingModel embeddingModel) {
        return new EmbeddingClientPortAdapter(embeddingModel);
    }
}
