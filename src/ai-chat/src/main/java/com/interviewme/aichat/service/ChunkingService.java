package com.interviewme.aichat.service;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.springai.ingestion.ContentEtlPipeline;
import com.interviewme.aichat.springai.ingestion.ParentChildTextSplitter;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.TenantFilterExpressions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits content into parent-child chunks for fine-grained retrieval.
 * Parent chunks = large context windows (~512 tokens).
 * Child chunks = small retrieval units (~128 tokens) linked to parent.
 *
 * <p>Spec 053 S-021 — on {@code impl/spring-ai} the body runs Spring AI's ETL shape
 * ({@link ContentEtlPipeline}: {@link ParentChildTextSplitter} → tenant metadata enricher →
 * {@link DocumentChunkVectorStore}). Boundaries, row order, NULL-embedding parents and the
 * "embedding failure stores the chunk without a vector" rule are main's. Public API unchanged
 * ({@link #splitText} is now public so the splitter can reuse it).
 */
@Service
@Slf4j
public class ChunkingService {

    private final DocumentChunkVectorStore chunkStore;
    private final ContentEtlPipeline pipeline;

    public ChunkingService(DocumentChunkVectorStore chunkStore, ContentEtlPipeline pipeline) {
        this.chunkStore = chunkStore;
        this.pipeline = pipeline;
    }

    /**
     * Remove every chunk for a content unit without rebuilding. Used when the
     * underlying entity is deleted or unpublished: the create/update path goes
     * through {@link #chunkAndStore} (which deletes-then-rebuilds), but the
     * delete path previously only removed the {@code content_embedding} row and
     * left the {@code document_chunk} rows behind. Those orphaned chunks carry
     * their own pgvector embedding + BM25 {@code search_vector}, so
     * {@code HybridRetrievalService} kept surfacing deleted skills/experiences.
     * (Orphaned-chunk incident.)
     */
    @Transactional
    public void deleteChunks(Long tenantId, ContentType contentType, Long contentId) {
        chunkStore.delete(TenantFilterExpressions.ofContent(tenantId, contentType, contentId));
    }

    @Transactional
    public void chunkAndStore(Long tenantId, ContentType contentType, Long contentId, String content) {
        // Delete existing chunks for this content (native bulk delete)
        chunkStore.delete(TenantFilterExpressions.ofContent(tenantId, contentType, contentId));

        if (content == null || content.isBlank()) {
            return;
        }

        int[] written = pipeline.ingestChunks(tenantId, contentType, contentId, content);
        if (written[0] == 0) {
            log.debug("Stored single chunk tenantId={} type={} contentId={}", tenantId, contentType, contentId);
            return;
        }
        log.info("Chunked content tenantId={} type={} contentId={} parents={} totalChildren={}",
            tenantId, contentType, contentId, written[0], written[1]);
    }

    public static List<String> splitText(String text, int chunkSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            // Try to break at sentence boundary
            if (end < text.length()) {
                int lastPeriod = text.lastIndexOf('.', end);
                if (lastPeriod > start + chunkSize / 2) {
                    end = lastPeriod + 1;
                }
            }
            chunks.add(text.substring(start, end).trim());
            // Terminate once the window reaches the end of the content. The
            // previous guard (start >= length) could never fire: end is capped
            // at length, so start = end - overlap saturates at length - overlap
            // (< length), trapping the loop at a fixed point and growing chunks
            // without bound -> OutOfMemoryError for any content longer than
            // chunkSize. (Incident 2026-06-25.)
            if (end >= text.length()) break;
            start = end - overlap;
        }
        return chunks;
    }
}
