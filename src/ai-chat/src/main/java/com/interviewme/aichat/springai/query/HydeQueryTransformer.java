package com.interviewme.aichat.springai.query;

import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.rag.RagSideCalls;
import com.interviewme.aichat.springai.retrieval.QueryEmbedder;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Spec 053 S-023 (C9) — Hypothetical Document Embeddings as a {@link QueryTransformer}.
 * Spring AI has no HyDE component, so it stays custom.
 *
 * <p>Asks the routed model for a short passage that would answer the question (main's prompt,
 * verbatim) and returns a query whose text is that passage, with
 * {@code context.hyde = true}: the retrieval side embeds it as a DOCUMENT
 * ({@code search_document:}) and searches the {@code content_embedding} lane only. The input
 * query's context is copied, never mutated.
 *
 * <p>No embedding model, a failed call or a blank passage → the input query unchanged (no
 * {@code hyde} flag), and the caller skips the HyDE lane, as on main. On success the turn's
 * {@link RagTrace} (when present) records the passage.
 */
@Component
@Slf4j
public class HydeQueryTransformer implements QueryTransformer {

    /** Main's {@code HyDEService.SYSTEM_PROMPT}, verbatim. */
    public static final String SYSTEM_PROMPT = """
        You expand search queries for a document retrieval system using the HyDE technique. \
        Given a question, write one short passage (3-5 sentences) resembling the kind of \
        document section that would contain the answer. This passage is only embedded to \
        retrieve semantically similar real documents — it is never shown to a user, so it \
        need not be accurate. Write in the question's language, describe relevant topics and \
        terminology, and avoid meta-commentary. Output only the passage.""";

    private final RagSideCalls calls;
    private final QueryEmbedder embedder;

    public HydeQueryTransformer(RagSideCalls calls, QueryEmbedder embedder) {
        this.calls = calls;
        this.embedder = embedder;
    }

    @Override
    public Query transform(Query query) {
        if (!embedder.available()) {
            return query;
        }
        Long tenantId = query.context().get(RagQueryContext.TENANT_ID) instanceof Number n ? n.longValue() : null;
        try {
            String passage = calls.call(tenantId, null, SYSTEM_PROMPT, query.text());
            if (passage == null || passage.isBlank()) {
                return query;
            }
            RagTrace trace = RagQueryContext.trace(query);
            if (trace != null) {
                trace.setHyde(true, passage);
            }
            Map<String, Object> ctx = new HashMap<>(query.context());
            ctx.put(RagQueryContext.HYDE, true);
            log.info("HyDE generated for query='{}' hypoDocLen={}", truncate(query.text()), passage.length());
            return query.mutate().text(passage).context(ctx).build();
        } catch (Exception e) {
            log.warn("HyDE generation failed, will use standard query embedding: {}", e.getMessage());
            return query;
        }
    }

    private static String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
