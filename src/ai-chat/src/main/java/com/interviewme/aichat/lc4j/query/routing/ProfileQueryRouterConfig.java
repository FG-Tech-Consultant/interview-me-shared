package com.interviewme.aichat.lc4j.query.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import com.interviewme.aichat.lc4j.retrieval.VectorLiterals;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.router.LanguageModelQueryRouter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-024 (C10) — the QUERY_ROUTING fallback. {@code c40dbcf} already used LangChain4j here
 * ({@code QueryRoutingConfig} + {@code ProfileContentRetriever}); this keeps that exact behaviour:
 * <ul>
 *   <li>a stock {@link LanguageModelQueryRouter} over a <b>bare</b> {@link OllamaChatModel}
 *       ({@code ai.ollama.chat-model}, builder defaults) — not routed through the LLM router, so no
 *       gate, no usage row, as before — with the default fallback strategy
 *       ({@code DO_NOT_ROUTE}: an unusable routing answer retrieves nothing);</li>
 *   <li>7 per-{@link ContentType} retrievers, same descriptions and order, each embedding the query
 *       itself ({@code "search_query: "} prefix) with a bare {@link OllamaEmbeddingModel}; a failed
 *       embedding yields no results for that type; each result is
 *       {@code "--- TYPE ---\n<text>"}.</li>
 * </ul>
 * The only change: the tenant is read from the query's invocation parameters
 * ({@link TenantFilters#tenantOf}) instead of {@code chatMemoryId} (the pipeline sets the former).
 * Same activation as before ({@code ai.ollama.base-url} set).
 */
@Configuration
@Slf4j
public class ProfileQueryRouterConfig {

    @Bean
    @ConditionalOnExpression("'${ai.ollama.base-url:}' != ''")
    public ProfileQueryRouter profileQueryRouter(ContentEmbeddingRepository repository, AiProperties ai) {
        OllamaChatModel chat = OllamaChatModel.builder()
                .baseUrl(ai.getOllama().getBaseUrl())
                .modelName(ai.getOllama().getChatModel())
                .build();
        OllamaEmbeddingModel embedding = OllamaEmbeddingModel.builder()
                .baseUrl(ai.getOllama().getBaseUrl())
                .modelName(ai.getOllama().getEmbeddingModel())
                .build();
        return build(chat, repository, embedding,
                ai.getEmbedding().getTopK(), ai.getEmbedding().getSimilarityThreshold());
    }

    /** The router; {@code embeddingModel} gets the {@code "search_query: "} prefix here. */
    public static ProfileQueryRouter build(ChatModel routingModel, ContentEmbeddingRepository repository,
                                           EmbeddingModel embeddingModel, int topK, double threshold) {
        Map<ContentRetriever, String> descriptions = new LinkedHashMap<>();
        Map<ContentRetriever, ContentType> types = new LinkedHashMap<>();
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.SKILL,
                "technical skills, programming languages, frameworks, tools, and technologies the candidate knows");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.STORY,
                "personal stories, case studies, challenges overcome, STAR format narratives");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.PROJECT,
                "software projects, applications built, technical implementations and architectures");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.JOB,
                "work experience, job history, companies, roles, responsibilities, employment dates");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.EDUCATION,
                "education background, degrees, universities, certifications, courses, academic qualifications");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.PROFILE_SUMMARY,
                "professional summary, career overview, headline, location");
        add(descriptions, types, repository, embeddingModel, topK, threshold, ContentType.LANGUAGE,
                "languages spoken, language proficiency, fluency levels, native language, multilingual abilities");

        LanguageModelQueryRouter router = new LanguageModelQueryRouter(routingModel, descriptions);
        log.info("Created LanguageModelQueryRouter with {} content type retrievers", descriptions.size());
        return new ProfileQueryRouter(router, types);
    }

    private static void add(Map<ContentRetriever, String> descriptions, Map<ContentRetriever, ContentType> types,
                            ContentEmbeddingRepository repository, EmbeddingModel embeddingModel, int topK,
                            double threshold, ContentType type, String description) {
        ContentRetriever retriever = new TypedRetriever(repository, embeddingModel, type, topK, threshold);
        descriptions.put(retriever, description);
        types.put(retriever, type);
    }

    /** One content type of the query's tenant, embedded per call (the pre-053 ProfileContentRetriever). */
    @Slf4j
    static final class TypedRetriever implements ContentRetriever {
        private final ContentEmbeddingRepository repository;
        private final EmbeddingModel embeddingModel;
        private final ContentType type;
        private final int topK;
        private final double threshold;

        TypedRetriever(ContentEmbeddingRepository repository, EmbeddingModel embeddingModel, ContentType type,
                       int topK, double threshold) {
            this.repository = repository;
            this.embeddingModel = embeddingModel;
            this.type = type;
            this.topK = topK;
            this.threshold = threshold;
        }

        @Override
        public List<Content> retrieve(Query query) {
            long tenantId = TenantFilters.tenantOf(query);
            float[] vector;
            try {
                vector = embeddingModel.embed("search_query: " + query.text()).content().vector();
            } catch (Exception e) {
                log.warn("Embedding generation failed for query routing (type={}): {}", type, e.getMessage());
                return Collections.emptyList();
            }
            List<ContentEmbedding> results = repository.findTopKBySimilarityAndType(
                    tenantId, VectorLiterals.toLiteral(vector), type.name(), topK, threshold);
            log.debug("Query routing type={} found {} results for tenantId={}", type, results.size(), tenantId);
            return results.stream()
                    .map(ce -> Content.from(TextSegment.from("--- " + ce.getContentType() + " ---\n" + ce.getContentText())))
                    .toList();
        }
    }
}
