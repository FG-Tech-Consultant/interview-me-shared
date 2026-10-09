package com.interviewme.aichat.lc4j.rerank;

import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ContentAggregator;
import dev.langchain4j.rag.query.Query;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Spec 053 L-025 (C11) — contextual compression of the retrieved DOCUMENTS (LangChain4j's
 * {@code CompressingQueryTransformer} compresses the query, not the documents, so this is
 * custom). Wraps the re-ranking aggregator and follows main's {@code ContextualCompressionService}
 * + the v1.87.0 safety net:
 * <ul>
 *   <li>the raw context (blocks + graph context, rendered by {@code renderer}) under 500 chars is
 *       kept as-is (no LLM call);</li>
 *   <li>otherwise one LLM call (same prompt, "maximum 500 words"); on failure the raw context is
 *       kept, truncated at 3000 chars with {@code "\n[truncated]"};</li>
 *   <li>an empty result or the sentinel {@value #SENTINEL} falls back to the raw context.</li>
 * </ul>
 * A compressed (or truncated) context is returned as ONE content flagged {@value #COMPRESSED}; the
 * injector passes it through verbatim. When the raw context is kept, the original contents are
 * returned and the injector renders them (graph context is computed once per call).
 */
@Slf4j
public class CompressingContentAggregator implements ContentAggregator {

    public static final String COMPRESSED = "compressed";
    public static final String SENTINEL = "No relevant information found.";
    static final int MAX_CONTEXT_LENGTH = 3000;
    static final int MIN_LENGTH = 500;
    static final String SYSTEM_PROMPT = """
        You are a context compression assistant. Given a user query and a set of retrieved \
        documents, extract ONLY the parts that are directly relevant to answering the query. \
        Remove irrelevant details, redundancies, and noise. Preserve important facts, numbers, \
        and specific details. Output the compressed context as a coherent summary. \
        If nothing is relevant, output "No relevant information found." \
        Keep the output concise — maximum 500 words.""";

    /** What happened, for the trace. */
    public record Outcome(String raw, String compressed, boolean rawKept) {
    }

    /** Decides, per call, whether compression runs and receives the outcome. */
    public interface Hooks {
        /** {@code false} = pass the delegate's contents through untouched. */
        boolean active();

        default void onOutcome(Outcome outcome, long elapsedMs) {
        }
    }

    private final ContentAggregator delegate;
    private final LlmRouterService router;
    private final Function<List<Content>, String> renderer;
    private final Hooks hooks;
    private final Function<Map<Query, Collection<List<Content>>>, Query> querySelector;

    /** Compresses toward the first query of the map (single-query use). */
    public CompressingContentAggregator(ContentAggregator delegate, LlmRouterService router,
                                        Function<List<Content>, String> renderer, Hooks hooks) {
        this(delegate, router, renderer, hooks, m -> m.keySet().iterator().next());
    }

    /** @param querySelector picks the query the context is compressed toward (the user's question) */
    public CompressingContentAggregator(ContentAggregator delegate, LlmRouterService router,
                                        Function<List<Content>, String> renderer, Hooks hooks,
                                        Function<Map<Query, Collection<List<Content>>>, Query> querySelector) {
        this.querySelector = querySelector;
        this.delegate = delegate;
        this.router = router;
        this.renderer = renderer;
        this.hooks = hooks;
    }

    @Override
    public List<Content> aggregate(Map<Query, Collection<List<Content>>> queryToContents) {
        List<Content> contents = delegate.aggregate(queryToContents);
        if (contents.isEmpty() || !hooks.active()) {
            return contents;
        }
        Query query = querySelector.apply(queryToContents);
        long t0 = System.nanoTime();
        String raw = renderer.apply(contents);
        String compressed = compress(query.text(), raw);
        String stripped = compressed == null ? "" : compressed.strip();
        boolean rawKept = stripped.isEmpty() || stripped.equalsIgnoreCase(SENTINEL);
        hooks.onOutcome(new Outcome(raw, compressed, rawKept), (System.nanoTime() - t0) / 1_000_000);
        if (rawKept || compressed.equals(raw)) {
            return contents;
        }
        return List.of(Content.from(TextSegment.from(compressed, Metadata.from(COMPRESSED, "true"))));
    }

    /** Main's {@code ContextualCompressionService.compress}. */
    String compress(String query, String retrievedContext) {
        if (retrievedContext == null || retrievedContext.isBlank() || retrievedContext.length() < MIN_LENGTH) {
            return retrievedContext;
        }
        try {
            String userPrompt = "Query: " + query + "\n\nDocuments:\n" + retrievedContext;
            String compressed = router.chatModel(null, null).chat(ChatRequest.builder()
                    .messages(SystemMessage.from(SYSTEM_PROMPT), UserMessage.from(userPrompt))
                    .build()).aiMessage().text();
            if (compressed != null && !compressed.isBlank()) {
                log.info("Context compressed: original={}chars compressed={}chars", retrievedContext.length(),
                        compressed.length());
                return compressed;
            }
        } catch (Exception e) {
            log.warn("Contextual compression failed, using original: {}", e.getMessage());
        }
        if (retrievedContext.length() > MAX_CONTEXT_LENGTH) {
            return retrievedContext.substring(0, MAX_CONTEXT_LENGTH) + "\n[truncated]";
        }
        return retrievedContext;
    }

    public static boolean isCompressed(Content content) {
        return content != null && "true".equals(content.textSegment().metadata().getString(COMPRESSED));
    }
}
