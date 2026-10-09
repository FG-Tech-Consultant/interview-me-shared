package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.model.ContentType;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.store.embedding.filter.Filter;

import java.util.function.Function;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * Spec 053 L-020 (C7) — {@code dynamicFilter} factories for {@code EmbeddingStoreContentRetriever}.
 *
 * <p>The tenant is read from the query's invocation parameters
 * ({@code query.metadata().invocationContext().invocationParameters().get("tenant_id")}), which the
 * RAG pipeline sets per call. {@code chatMemoryId} is never used (main's query router abused it as
 * the tenant carrier). A query without a tenant throws {@link MissingTenantFilterException}.
 */
public final class TenantFilters {

    /** Invocation-parameter key carrying the tenant of the retrieval call. */
    public static final String TENANT_PARAM = "tenant_id";

    private TenantFilters() {
    }

    /** Candidate chat scope: the query's tenant, every type except JOB_POSTING. */
    public static Function<Query, Filter> candidateChat() {
        return query -> candidateChat(tenantOf(query));
    }

    /** One content type of the query's tenant (query-routing lanes). */
    public static Function<Query, Filter> ofType(ContentType type) {
        return query -> ofType(tenantOf(query), type);
    }

    public static Filter candidateChat(long tenantId) {
        return metadataKey(RagSegments.TENANT_ID).isEqualTo(tenantId)
                .and(metadataKey(RagSegments.CONTENT_TYPE).isNotEqualTo(ContentType.JOB_POSTING.name()));
    }

    public static Filter ofType(long tenantId, ContentType type) {
        return metadataKey(RagSegments.TENANT_ID).isEqualTo(tenantId)
                .and(metadataKey(RagSegments.CONTENT_TYPE).isEqualTo(type.name()));
    }

    /** The tenant of the retrieval call; throws {@link MissingTenantFilterException} when absent. */
    public static long tenantOf(Query query) {
        Object tenant = null;
        if (query != null && query.metadata() != null) {
            InvocationContext ctx = query.metadata().invocationContext();
            InvocationParameters params = ctx != null ? ctx.invocationParameters() : null;
            if (params != null) {
                tenant = params.get(TENANT_PARAM);
            }
        }
        if (tenant instanceof Number n) {
            return n.longValue();
        }
        throw new MissingTenantFilterException("retrieval query carries no tenant_id invocation parameter");
    }
}
