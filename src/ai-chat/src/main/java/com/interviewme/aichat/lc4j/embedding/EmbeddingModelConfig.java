package com.interviewme.aichat.lc4j.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.model.Lc4jHttpTimeouts;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Spec 053 L-011 (C5) — the platform embedding model, selected by exactly main's conditions:
 * <ul>
 *   <li>OpenAI when {@code ai.embedding.provider != ollama} and an OpenAI key is set
 *       ({@code dimensions} pinned to {@code ai.embedding.dimension}, 768 — the C-008 fix);</li>
 *   <li>otherwise Ollama when {@code ai.ollama.base-url} is set ({@code nomic-embed-text});</li>
 *   <li>otherwise none — the {@link EmbeddingClient} port is absent and the RAG services skip
 *       embedding, as on main.</li>
 * </ul>
 * The model is {@code @Primary} because the (untouched) query-routing config still declares its own
 * {@code OllamaEmbeddingModel}. Each model is exposed twice: as the LangChain4j
 * {@link EmbeddingModel} (framework code wraps it in {@link NomicPrefixEmbeddingModel}) and as the
 * {@link EmbeddingClient} port (raw passthrough for the existing callers).
 */
@Configuration
@Slf4j
public class EmbeddingModelConfig {

    static final String OPENAI = "'${ai.embedding.provider:}' != 'ollama' and '${ai.openai.api-key:}' != ''";
    static final String OLLAMA = "'${ai.ollama.base-url:}' != '' and !(" + OPENAI + ")";

    @Bean
    @Primary
    @ConditionalOnExpression(OPENAI)
    public EmbeddingModel platformOpenAiEmbeddingModel(AiProperties ai) {
        log.info("OpenAI embedding model={} dimensions={}", ai.getOpenai().getEmbeddingModel(),
                ai.getEmbedding().getDimension());
        return OpenAiEmbeddingModel.builder()
                .httpClientBuilder(Lc4jHttpTimeouts.httpClientBuilder())
                .baseUrl(ai.getOpenai().getBaseUrl())
                .apiKey(ai.getOpenai().getApiKey())
                .modelName(ai.getOpenai().getEmbeddingModel())
                .dimensions(ai.getEmbedding().getDimension())
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .build();
    }

    @Bean
    @Primary
    @ConditionalOnExpression(OLLAMA)
    public EmbeddingModel platformOllamaEmbeddingModel(AiProperties ai) {
        log.info("Ollama embedding base-url={} model={}", ai.getOllama().getBaseUrl(),
                ai.getOllama().getEmbeddingModel());
        return OllamaEmbeddingModel.builder()
                .httpClientBuilder(Lc4jHttpTimeouts.httpClientBuilder())
                .baseUrl(ai.getOllama().getBaseUrl())
                .modelName(ai.getOllama().getEmbeddingModel())
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .build();
    }

    @Bean
    @ConditionalOnExpression(OPENAI)
    public EmbeddingClient openAiEmbeddingClientPort(AiProperties ai) {
        return new EmbeddingClientPortAdapter(platformOpenAiEmbeddingModel(ai));
    }

    @Bean
    @ConditionalOnExpression(OLLAMA)
    public EmbeddingClient ollamaEmbeddingClientPort(AiProperties ai) {
        return new EmbeddingClientPortAdapter(platformOllamaEmbeddingModel(ai));
    }
}
