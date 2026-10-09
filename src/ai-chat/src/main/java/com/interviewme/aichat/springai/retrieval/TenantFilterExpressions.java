package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentType;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Spec 053 S-020 (C7) — the portable {@link Filter.Expression}s RAG reads use. They are
 * passed per call (as {@code VectorStoreDocumentRetriever.FILTER_EXPRESSION} in the query /
 * advisor context, or on a {@code SearchRequest}) and translated by
 * {@link FilterExpressionTranslator} into the existing native repository queries.
 *
 * <p>Metadata keys are shared with ingestion ({@link RagDocuments}).
 */
public final class TenantFilterExpressions {

    private TenantFilterExpressions() {
    }

    /** Candidate chat: {@code tenant_id == t && content_type != 'JOB_POSTING'}. */
    public static Filter.Expression candidateChat(long tenantId) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(b.eq(RagDocuments.TENANT_ID, tenantId),
                b.ne(RagDocuments.CONTENT_TYPE, ContentType.JOB_POSTING.name())).build();
    }

    /** One content type: {@code tenant_id == t && content_type == T}. */
    public static Filter.Expression ofType(long tenantId, ContentType type) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(b.eq(RagDocuments.TENANT_ID, tenantId),
                b.eq(RagDocuments.CONTENT_TYPE, type.name())).build();
    }

    /** Several content types: {@code tenant_id == t && content_type IN [..]} (query routing). */
    public static Filter.Expression ofTypes(long tenantId, Collection<ContentType> types) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        List<Object> names = new ArrayList<>();
        for (ContentType t : types) names.add(t.name());
        return b.and(b.eq(RagDocuments.TENANT_ID, tenantId), b.in(RagDocuments.CONTENT_TYPE, names)).build();
    }

    /** One stored row: {@code tenant_id == t && content_type == T && content_id == id} (deletes). */
    public static Filter.Expression ofContent(long tenantId, ContentType type, long contentId) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(b.and(b.eq(RagDocuments.TENANT_ID, tenantId), b.eq(RagDocuments.CONTENT_TYPE, type.name())),
                b.eq(RagDocuments.CONTENT_ID, contentId)).build();
    }
}
