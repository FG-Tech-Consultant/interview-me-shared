package com.interviewme.aichat.lc4j.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import dev.langchain4j.model.embedding.EmbeddingModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spec 053 L-011 (C5) — the platform embedding model ({@link RestEmbeddingModel}: main's exact
 * HTTP requests behind the LangChain4j {@link EmbeddingModel} interface), selected by exactly
 * main's conditions:
 * <ul>
 *   <li>OpenAI when {@code ai.embedding.provider != ollama} and an OpenAI key is set
 *       (no {@code dimensions} parameter — the request is the same as {@code c40dbcf}'s);</li>
 *   <li>otherwise Ollama when {@code ai.ollama.base-url} is set ({@code nomic-embed-text});</li>
 *   <li>otherwise none — the {@link EmbeddingClient} port is absent and the RAG services skip
 *       embedding, as on main.</li>
 * </ul>
 * At most one of the two models exists, so no {@code @Primary} is needed (the query router reuses
 * this platform model; the separate routing {@code OllamaEmbeddingModel} was removed in L-024).
 * Each model is exposed twice: as the LangChain4j
 * {@link EmbeddingModel} (framework code wraps it in {@link NomicPrefixEmbeddingModel}) and as the
 * {@link EmbeddingClient} port (raw passthrough for the existing callers).
 */
@Configuration
@Slf4j
public class EmbeddingModelConfig {

    static final String OPENAI = "'${ai.embedding.provider:}' != 'ollama' and '${ai.openai.api-key:}' != ''";
    static final String OLLAMA = "'${ai.ollama.base-url:}' != '' and !(" + OPENAI + ")";

    @Bean
    @ConditionalOnExpression(OPENAI)
    public EmbeddingModel platformOpenAiEmbeddingModel(AiProperties ai) {
        log.info("OpenAI embedding model={}", ai.getOpenai().getEmbeddingModel());
        return RestEmbeddingModel.openAi(ai.getOpenai().getBaseUrl(), ai.getOpenai().getApiKey(),
                ai.getOpenai().getEmbeddingModel(), ai.getEmbedding().getDimension());
    }

    @Bean
    @ConditionalOnExpression(OLLAMA)
    public EmbeddingModel platformOllamaEmbeddingModel(AiProperties ai) {
        log.info("Ollama embedding base-url={} model={}", ai.getOllama().getBaseUrl(),
                ai.getOllama().getEmbeddingModel());
        return RestEmbeddingModel.ollama(ai.getOllama().getBaseUrl(), ai.getOllama().getEmbeddingModel(),
                ai.getEmbedding().getDimension());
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
