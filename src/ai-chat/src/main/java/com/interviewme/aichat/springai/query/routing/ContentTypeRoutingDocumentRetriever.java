package com.interviewme.aichat.springai.query.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import com.interviewme.aichat.springai.retrieval.TenantFilterExpressions;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-024 (C10) — LLM query routing over content types, as a {@link DocumentRetriever}.
 *
 * <p>Spring AI has no {@code QueryRouter} (LangChain4j's {@code LanguageModelQueryRouter}), so
 * this is the custom equivalent: ask the model which content types fit the question, then
 * search {@code content_embedding} with {@code tenant_id == t && content_type IN [..]}.
 *
 * <ul>
 *   <li>Prompt: LangChain4j's {@code LanguageModelQueryRouter} default template, verbatim, with
 *       main's seven option descriptions in main's order, sent as ONE user message (as
 *       LangChain4j's {@code ChatModel.chat(String)} does), so the same deterministic fake
 *       routes the same on both framework branches.</li>
 *   <li>Answer: {@code ChatClient...entity(ContentTypeSelectionConverter)} (comma-separated
 *       option numbers). A reply that does not parse, or selects nothing, routes to all seven
 *       types (LangChain4j {@code FallbackStrategy.ROUTE_TO_ALL}). A failed call propagates;
 *       the RAG pipeline then degrades to SIMPLE, as main did.</li>
 *   <li>Model: the routed client pinned to {@code ollama} when it is configured (main used a
 *       dedicated Ollama model, outside the router), else the routed default. Unlike main, the
 *       call is gated, fakeable and usage-tracked.</li>
 *   <li>Search: one {@code IN} search with {@code topK * types} so no type loses rows; results
 *       come back merged by cosine score instead of main's per-type concatenation.</li>
 * </ul>
 */
@Component
@Slf4j
public class ContentTypeRoutingDocumentRetriever implements DocumentRetriever {

    /** LangChain4j 1.x {@code LanguageModelQueryRouter} default prompt template. */
    public static final String ROUTING_TEMPLATE = """
            Based on the user query, determine the most suitable data source(s) to retrieve relevant information from the following options:
            {{options}}
            It is very important that your answer consists of either a single number or multiple numbers separated by commas and nothing else!
            User query: {{query}}""";

    /** Main's {@code QueryRoutingConfig} options, in main's order. */
    public static final Map<ContentType, String> OPTIONS;

    static {
        Map<ContentType, String> o = new LinkedHashMap<>();
        o.put(ContentType.SKILL, "technical skills, programming languages, frameworks, tools, and technologies the candidate knows");
        o.put(ContentType.STORY, "personal stories, case studies, challenges overcome, STAR format narratives");
        o.put(ContentType.PROJECT, "software projects, applications built, technical implementations and architectures");
        o.put(ContentType.JOB, "work experience, job history, companies, roles, responsibilities, employment dates");
        o.put(ContentType.EDUCATION, "education background, degrees, universities, certifications, courses, academic qualifications");
        o.put(ContentType.PROFILE_SUMMARY, "professional summary, career overview, headline, location");
        o.put(ContentType.LANGUAGE, "languages spoken, language proficiency, fluency levels, native language, multilingual abilities");
        OPTIONS = java.util.Collections.unmodifiableMap(o);
    }

    private static final String ROUTING_PROVIDER = "ollama";

    private final LlmRouterService router;
    private final ContentEmbeddingVectorStore contentStore;
    private final AiProperties aiProperties;

    public ContentTypeRoutingDocumentRetriever(LlmRouterService router, ContentEmbeddingVectorStore contentStore,
                                               AiProperties aiProperties) {
        this.router = router;
        this.contentStore = contentStore;
        this.aiProperties = aiProperties;
    }

    /** Main offered QUERY_ROUTING only when Ollama is configured; same condition. */
    public boolean enabled() {
        String base = aiProperties.getOllama().getBaseUrl();
        return base != null && !base.isBlank();
    }

    /** The rendered routing prompt for {@code question}. */
    public static String prompt(String question) {
        StringBuilder options = new StringBuilder();
        int id = 1;
        for (String description : OPTIONS.values()) {
            if (id > 1) options.append("\n");
            options.append(id++).append(": ").append(description);
        }
        return ROUTING_TEMPLATE.replace("{{options}}", options.toString()).replace("{{query}}", question);
    }

    /** The content types the model picks (all seven when its reply is unusable). */
    public List<ContentType> route(long tenantId, String question) {
        List<ContentType> all = new ArrayList<>(OPTIONS.keySet());
        String provider = router.hasProvider(ROUTING_PROVIDER) ? ROUTING_PROVIDER : null;
        ContentTypeSelection selection;
        try {
            selection = router.chatClient(provider, null).prompt()
                    .user(prompt(question))
                    .advisors(a -> a.params(LlmAdvisorContext.params(tenantId, null, null, null)))
                    .call()
                    .entity(new ContentTypeSelectionConverter(all));
        } catch (NumberFormatException e) {
            log.warn("Query routing reply did not parse, routing to all types: {}", e.getMessage());
            return all;
        }
        if (selection == null || selection.types().isEmpty()) {
            return all;
        }
        return selection.types();
    }

    @Override
    public List<Document> retrieve(Query query) {
        long tenantId = RagQueryContext.tenant(query);
        List<ContentType> types = route(tenantId, query.text());
        int topK = aiProperties.getEmbedding().getTopK();
        log.info("Query routing tenantId={} question='{}' routedTo={}", tenantId,
                query.text().length() > 50 ? query.text().substring(0, 50) + "..." : query.text(), types);
        return contentStore.similaritySearch(SearchRequest.builder()
                .query(query.text())
                .topK(topK * types.size())
                .similarityThreshold(aiProperties.getEmbedding().getSimilarityThreshold())
                .filterExpression(TenantFilterExpressions.ofTypes(tenantId, types))
                .build());
    }
}
