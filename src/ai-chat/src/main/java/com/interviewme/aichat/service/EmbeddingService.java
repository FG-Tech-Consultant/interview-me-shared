package com.interviewme.aichat.service;

import com.interviewme.aichat.lc4j.ingestion.ContentIngestor;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.lc4j.retrieval.VectorLiterals;
import com.interviewme.aichat.model.ContentType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Content-unit embeddings ({@code content_embedding}). Public API unchanged (Spec 053 stable port):
 * {@code ContentChangedEventListener} and {@code ReindexWorker} call it as on main.
 *
 * <p>Spec 053 L-021 — the bodies run LangChain4j ingestion: {@link ContentIngestor} (DOCUMENT
 * prefix + {@link ContentEmbeddingStore}, which keeps the native {@code ON CONFLICT} upsert).
 */
@Service
@Slf4j
public class EmbeddingService {

    private final ContentIngestor ingestor;
    private final ContentEmbeddingStore store;

    public EmbeddingService(ContentIngestor ingestor, ContentEmbeddingStore store) {
        this.ingestor = ingestor;
        this.store = store;
        if (!ingestor.canEmbedContent()) {
            log.warn("No embedding model configured - embedding generation will be skipped");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void generateEmbedding(Long tenantId, ContentType type, Long contentId, String contentText) {
        if (!ingestor.canEmbedContent()) {
            log.debug("Skipping embedding generation - no embedding model configured");
            return;
        }
        if (contentText == null || contentText.isBlank()) {
            log.warn("Skipping embedding of blank content tenantId={} type={} contentId={}", tenantId, type, contentId);
            return;
        }
        log.info("Generating embedding tenantId={} type={} contentId={}", tenantId, type, contentId);
        ingestor.ingestContent(tenantId, type, contentId, contentText);
        log.info("Embedding saved tenantId={} type={} contentId={}", tenantId, type, contentId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deleteEmbedding(Long tenantId, ContentType type, Long contentId) {
        log.info("Deleting embedding tenantId={} type={} contentId={}", tenantId, type, contentId);
        store.remove(RagSegments.contentEmbeddingId(tenantId, type.name(), contentId));
    }

    public static String floatArrayToString(float[] arr) {
        return VectorLiterals.toLiteral(arr);
    }
}
