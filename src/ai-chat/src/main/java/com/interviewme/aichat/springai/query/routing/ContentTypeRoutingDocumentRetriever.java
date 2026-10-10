package com.interviewme.aichat.springai.query.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.springai.embedding.NomicPrefix;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.QueryEmbedder;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import com.interviewme.aichat.springai.retrieval.TenantFilterExpressions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-024 (C10) — LLM query routing over content types, as a {@link DocumentRetriever}
 * (the last fallback of the default RAG chain, offered only when Ollama is configured).
 *
 * <p>Spring AI has no {@code QueryRouter}, so this is a custom equivalent of what {@code c40dbcf}
 * ran (LangChain4j's {@code LanguageModelQueryRouter} over seven {@code ProfileContentRetriever}s,
 * default {@code FallbackStrategy.DO_NOT_ROUTE}), with the same behaviour:
 * <ul>
 *   <li>Prompt: LangChain4j's router template, verbatim, with main's seven option descriptions
 *       in main's order, as ONE user message to a dedicated Ollama chat model
 *       ({@code ai.ollama.chat-model}, no options) called directly: not through the LLM
 *       router, so no gate, no fake-LLM harness and no usage row, as before.</li>
 *   <li>Reply: comma-separated option numbers, parsed in reply order (duplicates kept). A
 *       failed call or an unparsable reply routes NOWHERE (empty context), as
 *       {@code DO_NOT_ROUTE} did. An out-of-range number fails the retrieval (main's router
 *       returned a null retriever and the retrieval loop threw), which the chat engine turns
 *       into its retrieval-exception fallback.</li>
 *   <li>Search, per routed type in that order: embed {@code "search_query: " + q} (an
 *       embedding failure skips the type), then the top-K rows of that type; the lists are
 *       concatenated.</li>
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

    private static final List<ContentType> OPTION_TYPES = List.copyOf(OPTIONS.keySet());

    private final ContentEmbeddingVectorStore contentStore;
    private final QueryEmbedder embedder;
    private final AiProperties aiProperties;
    private volatile ChatModel routingModel;

    @Autowired
    public ContentTypeRoutingDocumentRetriever(ContentEmbeddingVectorStore contentStore, QueryEmbedder embedder,
                                               AiProperties aiProperties) {
        this(contentStore, embedder, aiProperties, null);
    }

    /** @param routingModel the routing model (tests); null = the dedicated Ollama model, built on first use */
    public ContentTypeRoutingDocumentRetriever(ContentEmbeddingVectorStore contentStore, QueryEmbedder embedder,
                                               AiProperties aiProperties, ChatModel routingModel) {
        this.contentStore = contentStore;
        this.embedder = embedder;
        this.aiProperties = aiProperties;
        this.routingModel = routingModel;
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

    /**
     * The content types the model picks, in reply order. Empty when the call fails or the
     * reply does not parse; a {@code null} element for an out-of-range option number.
     */
    public List<ContentType> route(String question) {
        try {
            String reply = model().call(new Prompt(new UserMessage(prompt(question))))
                    .getResult().getOutput().getText();
            return parse(reply);
        } catch (Exception e) {
            log.warn("Failed to route query '{}'", question, e);
            return List.of();
        }
    }

    /** LangChain4j {@code LanguageModelQueryRouter.parse}: split on commas, trim, 1-based ids. */
    static List<ContentType> parse(String reply) {
        List<ContentType> out = new ArrayList<>();
        for (String part : Arrays.asList(reply.split(","))) {
            int id = Integer.parseInt(part.trim());
            out.add(id >= 1 && id <= OPTION_TYPES.size() ? OPTION_TYPES.get(id - 1) : null);
        }
        return out;
    }

    @Override
    public List<Document> retrieve(Query query) {
        long tenantId = RagQueryContext.tenant(query);
        List<ContentType> types = route(query.text());
        log.info("Query routing tenantId={} question='{}' routedTo=[{}]", tenantId,
                query.text().length() > 50 ? query.text().substring(0, 50) + "..." : query.text(),
                String.join(",", types.stream().filter(t -> t != null).map(ContentType::name).toList()));
        int topK = aiProperties.getEmbedding().getTopK();
        double threshold = aiProperties.getEmbedding().getSimilarityThreshold();
        List<Document> out = new ArrayList<>();
        for (ContentType type : types) {
            if (type == null) {
                throw new NullPointerException("Query routing selected an unknown option");
            }
            try {
                embedder.embed(NomicPrefix.query(query.text()));
            } catch (Exception e) {
                log.warn("Embedding generation failed for query routing (type={}): {}", type, e.getMessage());
                continue;
            }
            out.addAll(contentStore.similaritySearch(SearchRequest.builder()
                    .query(query.text())
                    .topK(topK)
                    .similarityThreshold(threshold)
                    .filterExpression(TenantFilterExpressions.ofType(tenantId, type))
                    .build()));
        }
        return out;
    }

    private ChatModel model() {
        ChatModel m = routingModel;
        if (m == null) {
            synchronized (this) {
                if (routingModel == null) {
                    routingModel = OllamaChatModel.builder()
                            .ollamaApi(OllamaApi.builder().baseUrl(aiProperties.getOllama().getBaseUrl()).build())
                            .defaultOptions(OllamaChatOptions.builder()
                                    .model(aiProperties.getOllama().getChatModel())
                                    .build())
                            // LangChain4j's OllamaChatModel default: 2 retries (3 attempts).
                            .retryTemplate(RetryTemplate.builder().maxAttempts(3).fixedBackoff(1000).build())
                            .build();
                }
                m = routingModel;
            }
        }
        return m;
    }
}
