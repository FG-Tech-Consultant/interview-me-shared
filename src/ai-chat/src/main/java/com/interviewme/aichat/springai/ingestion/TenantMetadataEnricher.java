package com.interviewme.aichat.springai.ingestion;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentTransformer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-021 (C6) — stamps the tenant coordinates every RAG row is keyed by, as a
 * {@link DocumentTransformer} in the ETL chain.
 *
 * <p>Sets {@code tenant_id}, {@code content_type}, {@code content_id} and {@code source}
 * ({@code content_embedding} for a whole content unit, {@code document_chunk} for a chunk, i.e.
 * a document carrying {@code chunk_index}), and the deterministic id:
 * {@code ce:{tenant}:{type}:{contentId}} for a content unit, the provisional
 * {@code chunk:{tenant}:{type}:{contentId}:{chunkIndex}} for a chunk (its {@code chunk:{dbId}}
 * id exists only once the row is stored). {@code parent_chunk_id} is set by
 * {@link ContentEtlPipeline} once the parent row exists.
 */
public class TenantMetadataEnricher implements DocumentTransformer {

    private final long tenantId;
    private final ContentType type;
    private final long contentId;

    public TenantMetadataEnricher(long tenantId, ContentType type, long contentId) {
        this.tenantId = tenantId;
        this.type = type;
        this.contentId = contentId;
    }

    @Override
    public List<Document> apply(List<Document> documents) {
        List<Document> out = new ArrayList<>(documents.size());
        for (Document d : documents) {
            Map<String, Object> md = new HashMap<>(d.getMetadata());
            md.put(RagDocuments.TENANT_ID, tenantId);
            md.put(RagDocuments.CONTENT_TYPE, type.name());
            md.put(RagDocuments.CONTENT_ID, contentId);
            Object index = md.get(RagDocuments.CHUNK_INDEX);
            String id;
            if (index instanceof Number n) {
                md.put(RagDocuments.SOURCE, RagDocuments.SOURCE_CHUNK);
                id = RagDocuments.provisionalChunkId(tenantId, type, contentId, n.intValue());
                if (ParentChildTextSplitter.ROLE_PARENT.equals(md.get(ParentChildTextSplitter.CHUNK_ROLE))) {
                    id = id + ":parent";
                }
            } else {
                md.put(RagDocuments.SOURCE, RagDocuments.SOURCE_CONTENT);
                id = RagDocuments.contentId(tenantId, type, contentId);
            }
            out.add(Document.builder().id(id).text(d.getText()).metadata(md).build());
        }
        return out;
    }
}
