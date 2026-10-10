package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.lang.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Spec 053 S-022/S-026 — keys the RAG components read from a {@link Query}'s context.
 *
 * <p>When the components run inside a {@code RetrievalAugmentationAdvisor} the query context
 * IS the advisor context, so the tenant is the same {@link LlmAdvisorContext#TENANT_ID} param
 * the caller sets for usage attribution ({@code .advisors(a -> a.params(..))}); a
 * {@link VectorStoreDocumentRetriever#FILTER_EXPRESSION} carrying {@code tenant_id ==} is
 * accepted too.
 */
public final class RagQueryContext {

    /** Tenant of the query (same key as the advisor param). */
    public static final String TENANT_ID = LlmAdvisorContext.TENANT_ID;
    /** Number of fused documents a hybrid retrieval keeps per query (lanes over-fetch 3x). */
    public static final String FUSED_K = "rag_fused_k";
    /** The {@link RagTrace} of the turn; set on the primary query only (lanes are traced once). */
    public static final String TRACE = "rag_trace";
    /** Boolean: the query text is a HyDE passage (embedded as a document, content lane only). */
    public static final String HYDE = "hyde";
    /** Rendered Graph RAG context string ({@code --- Graph Context ---} block), when enriched. */
    public static final String GRAPH_CONTEXT = "rag_graph_context";
    /** The rendered context the {@code SystemPromptQueryAugmenter} produced. */
    public static final String RAG_CONTEXT = "rag_context";

    private RagQueryContext() {
    }

    /** The tenant, or {@link MissingTenantFilterException}. */
    public static long tenant(Query query) {
        Object t = query.context().get(TENANT_ID);
        if (t instanceof Number n) {
            return n.longValue();
        }
        Long fromFilter = FilterExpressionTranslator.tenantOf(query.context().get(VectorStoreDocumentRetriever.FILTER_EXPRESSION));
        if (fromFilter != null) {
            return fromFilter;
        }
        throw new MissingTenantFilterException("RAG query has no tenant in its context");
    }

    @Nullable
    public static RagTrace trace(Query query) {
        return query.context().get(TRACE) instanceof RagTrace t ? t : null;
    }

    public static int fusedK(Query query, int fallback) {
        return query.context().get(FUSED_K) instanceof Number n ? n.intValue() : fallback;
    }

    public static boolean hyde(Query query) {
        return Boolean.TRUE.equals(query.context().get(HYDE));
    }

    /** A mutable context for one turn. */
    public static Map<String, Object> of(long tenantId, int fusedK, @Nullable RagTrace trace) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put(TENANT_ID, tenantId);
        ctx.put(FUSED_K, fusedK);
        if (trace != null) ctx.put(TRACE, trace);
        return ctx;
    }

    /** Index of a secondary multi-query variant (keeps equal-text variants distinct map keys). */
    public static final String VARIANT = "rag_variant";

    /** A secondary multi-query variant: {@link #untraced} plus its index in the expansion. */
    public static Query variant(Query query, int index) {
        Map<String, Object> ctx = new HashMap<>(query.context());
        ctx.remove(TRACE);
        ctx.put(VARIANT, index);
        return query.mutate().context(ctx).build();
    }

    /** {@code query} with a copy of its context minus the trace (secondary multi-query variants). */
    public static Query untraced(Query query) {
        Map<String, Object> ctx = new HashMap<>(query.context());
        ctx.remove(TRACE);
        return query.mutate().context(ctx).build();
    }
}
