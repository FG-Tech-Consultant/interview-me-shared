package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Spec 053 L-022 (C8) — the lexical (Postgres full-text, BM25-like {@code ts_rank_cd}) lanes as a
 * LangChain4j {@link ContentRetriever}. LangChain4j has no BM25 retriever for Postgres, so this
 * stays custom: it runs the EXISTING tsquery repository methods (no new SQL).
 *
 * <ul>
 *   <li>{@link Lane#CHUNK} — {@code document_chunk} via {@code findByBm25};</li>
 *   <li>{@link Lane#CONTENT} — {@code content_embedding} via {@code findContentEmbeddingByBm25}
 *       (non-chunked content). As on main, a failure of this lane is logged and yields nothing.</li>
 * </ul>
 * The tenant comes from the query's invocation parameters ({@link TenantFilters#tenantOf}); a query
 * without one throws {@link MissingTenantFilterException}.
 */
@Slf4j
public class Bm25ContentRetriever implements ContentRetriever {

    public enum Lane { CHUNK, CONTENT }

    private final Lane lane;
    private final DocumentChunkRepository repository;
    private final Function<Query, Integer> maxResults;

    public Bm25ContentRetriever(Lane lane, DocumentChunkRepository repository, Function<Query, Integer> maxResults) {
        this.lane = lane;
        this.repository = repository;
        this.maxResults = maxResults;
    }

    public Lane lane() {
        return lane;
    }

    @Override
    public List<Content> retrieve(Query query) {
        long tenantId = TenantFilters.tenantOf(query);
        int k = maxResults.apply(query);
        List<Content> out = new ArrayList<>();
        if (lane == Lane.CHUNK) {
            for (DocumentChunk c : repository.findByBm25(tenantId, query.text(), k)) {
                out.add(Content.from(RagSegments.fromChunk(c)));
            }
            return out;
        }
        try {
            for (Object[] row : repository.findContentEmbeddingByBm25(tenantId, query.text(), k)) {
                out.add(Content.from(RagSegments.fromContentEmbeddingRow(row)));
            }
        } catch (Exception e) {
            log.warn("BM25 search on content_embedding failed: {}", e.getMessage());
            return List.of();
        }
        return out;
    }

    @Override
    public String toString() {
        return "Bm25ContentRetriever[" + lane + "]";
    }
}
