package com.interviewme.aichat.lc4j.query.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.embedding.NomicPrefixEmbeddingModel;
import com.interviewme.aichat.lc4j.rag.RunScopedEmbeddingModel;
import com.interviewme.aichat.lc4j.rag.TracingContentRetriever;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.rag.query.router.LanguageModelQueryRouter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spec 053 L-024 (C10) — replaces main's {@code QueryRoutingConfig} + {@code ProfileContentRetriever}.
 *
 * <p>A stock {@link LanguageModelQueryRouter} picks among 7 per-{@link ContentType} retrievers
 * (same descriptions, same order as main). Differences from main, all deliberate:
 * <ul>
 *   <li>the routing model is {@code router.chatModel("ollama", null)} — still main's Ollama chat
 *       model when it is configured, but now gated, usage-tracked and fakeable (main called a bare
 *       {@code OllamaChatModel} bean, bypassing the router);</li>
 *   <li>each retriever is a stock {@link EmbeddingStoreContentRetriever} over
 *       {@link ContentEmbeddingStore} with {@code dynamicFilter(TenantFilters.ofType(T))}: the
 *       tenant comes from the invocation parameters, never from {@code chatMemoryId};</li>
 *   <li>{@link LanguageModelQueryRouter.FallbackStrategy#ROUTE_TO_ALL}: an unusable routing answer
 *       searches every type (main's default {@code DO_NOT_ROUTE} returned nothing).</li>
 * </ul>
 * Same activation as main ({@code ai.ollama.base-url} set) so QUERY_ROUTING keeps its position in
 * the fallback chain; it also needs the platform embedding model.
 */
@Configuration
@Slf4j
public class ProfileQueryRouterConfig {

    /** Main's routing provider: the local Ollama chat model (default provider when absent). */
    static final String ROUTING_PROVIDER = "ollama";

    @Bean
    @ConditionalOnExpression("'${ai.ollama.base-url:}' != ''")
    public ProfileQueryRouter profileQueryRouter(LlmRouterService router, ContentEmbeddingStore store,
                                                 ObjectProvider<EmbeddingModel> embeddingModel, AiProperties ai) {
        EmbeddingModel model = embeddingModel.getIfAvailable();
        if (model == null) {
            log.warn("Query routing disabled: no embedding model");
            return null;
        }
        return build(router.chatModel(ROUTING_PROVIDER, null), store, model,
                ai.getEmbedding().getTopK(), ai.getEmbedding().getSimilarityThreshold());
    }

    /** The router over {@code store}; {@code embeddingModel} is the raw platform model (the query prefix is added here). */
    public static ProfileQueryRouter build(ChatModel routingModel, ContentEmbeddingStore store,
                                           EmbeddingModel embeddingModel, int topK, double threshold) {
        EmbeddingModel queryEmbedder = new RunScopedEmbeddingModel(NomicPrefixEmbeddingModel.query(embeddingModel), "query");
        Map<ContentRetriever, String> descriptions = new LinkedHashMap<>();
        Map<ContentRetriever, ContentType> types = new LinkedHashMap<>();
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.SKILL,
                "technical skills, programming languages, frameworks, tools, and technologies the candidate knows");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.STORY,
                "personal stories, case studies, challenges overcome, STAR format narratives");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.PROJECT,
                "software projects, applications built, technical implementations and architectures");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.JOB,
                "work experience, job history, companies, roles, responsibilities, employment dates");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.EDUCATION,
                "education background, degrees, universities, certifications, courses, academic qualifications");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.PROFILE_SUMMARY,
                "professional summary, career overview, headline, location");
        add(descriptions, types, store, queryEmbedder, topK, threshold, ContentType.LANGUAGE,
                "languages spoken, language proficiency, fluency levels, native language, multilingual abilities");

        LanguageModelQueryRouter router = LanguageModelQueryRouter.builder()
                .chatModel(routingModel)
                .retrieverToDescription(descriptions)
                .fallbackStrategy(LanguageModelQueryRouter.FallbackStrategy.ROUTE_TO_ALL)
                .build();
        log.info("Created LanguageModelQueryRouter with {} content type retrievers", descriptions.size());
        return new ProfileQueryRouter(router, types);
    }

    private static void add(Map<ContentRetriever, String> descriptions, Map<ContentRetriever, ContentType> types,
                            ContentEmbeddingStore store, EmbeddingModel queryEmbedder, int topK, double threshold,
                            ContentType type, String description) {
        ContentRetriever retriever = TracingContentRetriever.routed(EmbeddingStoreContentRetriever.builder()
                .embeddingStore(store)
                .embeddingModel(queryEmbedder)
                .maxResults(topK)
                .minScore(threshold)
                .dynamicFilter(TenantFilters.ofType(type))
                .displayName("profile-" + type.name().toLowerCase())
                .build(), type.name());
        descriptions.put(retriever, description);
        types.put(retriever, type);
    }
}
