package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-026 (C12) — main's degraded-retrieval chain as a {@link DocumentRetriever}:
 * try each named retriever in order; a failure marks the fallback on the turn's
 * {@link RagTrace} ({@code "<name> failed: <message>"}, the resolved path moves on) and the
 * next one runs. The last one's failure propagates.
 *
 * <p>The default chain (built by {@link AdvisorRegistry#defaultAdvisor()}) is main's
 * {@code HYBRID_GRAPH(_RERANK)} → {@code HYBRID(_RERANK)} → {@code QUERY_ROUTING} (when
 * Ollama is configured) / {@code SIMPLE}. An {@code ADVANCED_FULL} head is added when an extra
 * LLM stage is enabled.
 */
@Slf4j
public class FallbackDocumentRetriever implements DocumentRetriever {

    private final Map<String, DocumentRetriever> chain;

    /** {@code chain}: resolved-path name → retriever, in fallback order (at least one). */
    public FallbackDocumentRetriever(Map<String, DocumentRetriever> chain) {
        if (chain.isEmpty()) {
            throw new IllegalArgumentException("Fallback chain needs at least one retriever");
        }
        this.chain = new LinkedHashMap<>(chain);
    }

    @Override
    public List<Document> retrieve(Query query) {
        RagTrace trace = RagQueryContext.trace(query);
        List<Map.Entry<String, DocumentRetriever>> steps = new ArrayList<>(chain.entrySet());
        for (int i = 0; i < steps.size(); i++) {
            Map.Entry<String, DocumentRetriever> step = steps.get(i);
            if (trace != null) trace.setResolvedPath(step.getKey());
            try {
                return step.getValue().retrieve(query);
            } catch (RuntimeException e) {
                if (i == steps.size() - 1) {
                    throw e;
                }
                log.warn("{} retrieval failed, falling back: {}", step.getKey(), e.getMessage());
                if (trace != null) trace.markFallback(step.getKey() + " failed: " + e.getMessage());
            }
        }
        throw new IllegalStateException("unreachable");
    }

    public List<String> names() {
        return List.copyOf(chain.keySet());
    }
}
