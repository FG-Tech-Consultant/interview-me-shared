package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-022 (C8) — the lexical lane as a {@link DocumentRetriever}. Spring AI has no
 * BM25/full-text retriever, so this stays custom: it calls main's PostgreSQL
 * {@code tsvector}/{@code ts_rank_cd} queries ({@code findByBm25} for chunks,
 * {@code findContentEmbeddingByBm25} for content rows), whose SQL carries the tenant and
 * JOB_POSTING predicates.
 *
 * <p>The tenant comes from the query context ({@link RagQueryContext#tenant}); without one it
 * throws {@link MissingTenantFilterException}. It over-fetches {@code fusedK * 3} rows, like
 * main. A failing content-row search degrades to no hits (as on main); a failing chunk search
 * propagates. Each result is tagged with its lane and 1-based lane rank for the RRF joiner.
 */
@Slf4j
public class Bm25DocumentRetriever implements DocumentRetriever {

    public enum Lane { CHUNK, CONTENT }

    private final Lane lane;
    private final DocumentChunkRepository repository;
    private final int defaultFusedK;

    public Bm25DocumentRetriever(Lane lane, DocumentChunkRepository repository, int defaultFusedK) {
        this.lane = lane;
        this.repository = repository;
        this.defaultFusedK = defaultFusedK;
    }

    @Override
    public List<Document> retrieve(Query query) {
        long tenantId = RagQueryContext.tenant(query);
        int fetchK = RagQueryContext.fusedK(query, defaultFusedK) * 3;
        List<Document> hits = lane == Lane.CHUNK ? chunks(tenantId, query.text(), fetchK)
                : contents(tenantId, query.text(), fetchK);
        List<Document> out = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            out.add(RagDocuments.with(hits.get(i),
                    Map.of(RagDocuments.LANE, RagDocuments.LANE_LEXICAL, RagDocuments.LANE_RANK, i + 1)));
        }
        return out;
    }

    private List<Document> chunks(long tenantId, String text, int fetchK) {
        List<Document> out = new ArrayList<>();
        for (DocumentChunk c : repository.findByBm25(tenantId, text, fetchK)) {
            out.add(RagDocuments.fromChunk(c, null));
        }
        return out;
    }

    private List<Document> contents(long tenantId, String text, int fetchK) {
        try {
            List<Document> out = new ArrayList<>();
            for (Object[] row : repository.findContentEmbeddingByBm25(tenantId, text, fetchK)) {
                ContentEmbedding ce = new ContentEmbedding();
                ce.setId(((Number) row[0]).longValue());
                ce.setTenantId(((Number) row[1]).longValue());
                ce.setContentType(ContentType.valueOf((String) row[2]));
                ce.setContentId(((Number) row[3]).longValue());
                ce.setContentText((String) row[4]);
                out.add(RagDocuments.fromContent(ce, null));
            }
            return out;
        } catch (Exception e) {
            log.warn("BM25 search on content_embedding failed: {}", e.getMessage());
            return List.of();
        }
    }
}
