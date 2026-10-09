package com.interviewme.aichat.springai.rerank;

import com.interviewme.aichat.springai.rag.RagSideCalls;
import com.interviewme.aichat.springai.rag.SystemPromptQueryAugmenter;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-025 (C11) — contextual compression of the retrieved DOCUMENTS as a
 * {@link DocumentPostProcessor}. Spring AI's {@code CompressionQueryTransformer} compresses
 * the query (with history), not the context, so this stays custom: main's
 * {@code ContextualCompressionService} rules on the routed client.
 *
 * <ul>
 *   <li>{@link #compress}: blank or under 500 chars → unchanged; otherwise the LLM extracts
 *       the relevant parts (at most 500 words, main's prompt verbatim); a failed or blank
 *       reply falls back to the context truncated at 3000 chars (+ {@code "\n[truncated]"}).</li>
 *   <li>{@link #process}: renders the documents (plus the Graph RAG block from the query
 *       context) exactly as the augmenter would, compresses that, and returns ONE synthesized
 *       document ({@link #SYNTHESIZED} = true) carrying the compressed context. When the model
 *       answers {@value #SENTINEL} or nothing, the raw documents are returned (main's v1.87.0
 *       safety net).</li>
 * </ul>
 */
@Component
@Slf4j
public class CompressionPostProcessor implements DocumentPostProcessor {

    /** Metadata flag of the single document that carries an already-rendered context. */
    public static final String SYNTHESIZED = "synthesized_context";
    public static final String SENTINEL = "No relevant information found.";

    static final int MAX_CONTEXT_LENGTH = 3000;
    static final String SYSTEM_PROMPT = """
        You are a context compression assistant. Given a user query and a set of retrieved \
        documents, extract ONLY the parts that are directly relevant to answering the query. \
        Remove irrelevant details, redundancies, and noise. Preserve important facts, numbers, \
        and specific details. Output the compressed context as a coherent summary. \
        If nothing is relevant, output "No relevant information found." \
        Keep the output concise — maximum 500 words.""";

    private final RagSideCalls calls;

    public CompressionPostProcessor(RagSideCalls calls) {
        this.calls = calls;
    }

    @Override
    public List<Document> process(Query query, List<Document> documents) {
        if (documents.isEmpty()) {
            return documents;
        }
        Long tenantId = query.context().get(RagQueryContext.TENANT_ID) instanceof Number n ? n.longValue() : null;
        Object graph = query.context().get(RagQueryContext.GRAPH_CONTEXT);
        String raw = SystemPromptQueryAugmenter.render(documents, graph instanceof String g ? g : "");
        String compressed = compress(tenantId, query.text(), raw);
        if (emptied(compressed)) {
            return documents;
        }
        return List.of(Document.builder().text(compressed).metadata(Map.of(SYNTHESIZED, true)).build());
    }

    /** True when the compression output must not replace the raw context. */
    public static boolean emptied(@Nullable String compressed) {
        String s = compressed == null ? "" : compressed.strip();
        return s.isEmpty() || s.equalsIgnoreCase(SENTINEL);
    }

    /** Main's {@code ContextualCompressionService.compress}. */
    public String compress(@Nullable Long tenantId, String query, String retrievedContext) {
        if (retrievedContext == null || retrievedContext.isBlank()) {
            return retrievedContext;
        }
        if (retrievedContext.length() < 500) {
            return retrievedContext;
        }
        try {
            String compressed = calls.call(tenantId, null, SYSTEM_PROMPT,
                    "Query: " + query + "\n\nDocuments:\n" + retrievedContext);
            if (compressed != null && !compressed.isBlank()) {
                double ratio = compressed.length() * 100.0 / retrievedContext.length();
                log.info("Context compressed: original={}chars compressed={}chars ratio={}%",
                        retrievedContext.length(), compressed.length(), String.format("%.1f", ratio));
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
}
