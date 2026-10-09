package com.interviewme.aichat.service;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.springai.ingestion.ContentEtlPipeline;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Indexes one content unit into {@code content_embedding}.
 *
 * <p>Spec 053 S-021 — on {@code impl/spring-ai} the body runs Spring AI's ETL shape
 * ({@link ContentEtlPipeline}: tenant metadata enricher → {@code VectorStore.add}); the store
 * adapter embeds with the {@code search_document:} prefix and keeps main's native
 * {@code ON CONFLICT} upsert. Public API unchanged.
 */
@Service
@Slf4j
public class EmbeddingService {

    private final ContentEtlPipeline pipeline;
    private final ContentEmbeddingVectorStore contentStore;

    public EmbeddingService(ContentEtlPipeline pipeline, ContentEmbeddingVectorStore contentStore) {
        this.pipeline = pipeline;
        this.contentStore = contentStore;
        if (!contentStore.canEmbed()) {
            log.warn("No EmbeddingModel configured - embedding generation will be skipped");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void generateEmbedding(Long tenantId, ContentType type, Long contentId, String contentText) {
        if (!contentStore.canEmbed()) {
            log.debug("Skipping embedding generation - no EmbeddingModel configured");
            return;
        }
        log.info("Generating embedding tenantId={} type={} contentId={}", tenantId, type, contentId);
        pipeline.ingestContent(tenantId, type, contentId, contentText);
        log.info("Embedding saved tenantId={} type={} contentId={}", tenantId, type, contentId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deleteEmbedding(Long tenantId, ContentType type, Long contentId) {
        log.info("Deleting embedding tenantId={} type={} contentId={}", tenantId, type, contentId);
        contentStore.delete(List.of(RagDocuments.contentId(tenantId, type, contentId)));
    }

    public static String floatArrayToString(float[] arr) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(arr[i]);
        }
        sb.append("]");
        return sb.toString();
    }
}
