package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Spec 053 L-020/L-021 (C6/C7) — {@link EmbeddingStore} over the EXISTING {@code document_chunk}
 * table (parent-child chunks; parents carry a NULL embedding, which is why a stock pgvector store
 * cannot hold them).
 *
 * <ul>
 *   <li><b>search</b> requires the candidate-chat tenant filter and runs the existing
 *       {@code findByVectorSimilarity} query (rows without an embedding never match). There is no
 *       per-type chunk query, so a {@code content_type} restriction is rejected.</li>
 *   <li><b>addParent</b> inserts a parent (no embedding) and returns its id; <b>addAll</b> inserts
 *       children / single chunks with the {@code parent_chunk_id} and {@code chunk_index} carried in
 *       the segment metadata. A NULL embedding is allowed (main stored chunks without embedding when
 *       the embedding call failed, so BM25 still finds them).</li>
 *   <li><b>removeAll()</b> is the explicit admin purge.</li>
 * </ul>
 */
@Component
@Slf4j
public class DocumentChunkStore implements EmbeddingStore<TextSegment> {

    private final DocumentChunkRepository repository;

    public DocumentChunkStore(DocumentChunkRepository repository) {
        this.repository = repository;
    }

    // ── search ──────────────────────────────────────────────────────────────

    @Override
    public EmbeddingSearchResult<TextSegment> search(EmbeddingSearchRequest request) {
        FilterTranslator.TenantQuery tq = FilterTranslator.translate(request.filter());
        if (!tq.anyType()) {
            throw new IllegalArgumentException("document_chunk search supports only the candidate-chat scope");
        }
        float[] q = request.queryEmbedding().vector();
        List<DocumentChunk> rows = repository.findByVectorSimilarity(tq.tenantId(), VectorLiterals.toLiteral(q),
                request.maxResults(), request.minScore());
        List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            DocumentChunk c = rows.get(i);
            TextSegment segment = RagSegments.fromChunk(c);
            matches.add(new EmbeddingMatch<>(VectorLiterals.score(q, c.getEmbedding(), i), RagSegments.id(segment),
                    null, segment));
        }
        return new EmbeddingSearchResult<>(matches);
    }

    /** Parent chunk text by id (parent expansion), never crossing tenants. */
    public Optional<String> parentText(long tenantId, Long parentChunkId) {
        if (parentChunkId == null) return Optional.empty();
        return repository.findById(parentChunkId)
                .filter(p -> p.getTenantId() == null || p.getTenantId() == tenantId)
                .map(DocumentChunk::getChunkText);
    }

    // ── writes ──────────────────────────────────────────────────────────────

    /** Inserts a parent chunk (no embedding) and returns its id (main's insert-then-requery). */
    public Long addParent(long tenantId, ContentType type, long contentId, int parentIndex, String text) {
        repository.insertChunk(tenantId, type.name(), contentId, null, parentIndex, text, null);
        return repository.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(tenantId, type, contentId).stream()
                .filter(c -> c.getChunkIndex() == parentIndex && c.getParentChunkId() == null)
                .map(DocumentChunk::getId)
                .findFirst()
                .orElse(null);
    }

    /** Deletes every chunk of one content unit (native bulk delete). */
    public void removeContent(long tenantId, ContentType type, long contentId) {
        repository.deleteByTenantIdAndContentTypeAndContentId(tenantId, type.name(), contentId);
    }

    @Override
    public List<String> addAll(List<Embedding> embeddings, List<TextSegment> segments) {
        if (embeddings.size() != segments.size()) {
            throw new IllegalArgumentException("embeddings and segments differ in size");
        }
        if (segments.isEmpty()) return List.of();
        Long tenantId = null;
        String type = null;
        Long contentId = null;
        for (int i = 0; i < segments.size(); i++) {
            TextSegment s = segments.get(i);
            tenantId = require(s.metadata().getLong(RagSegments.TENANT_ID), RagSegments.TENANT_ID);
            type = require(s.metadata().getString(RagSegments.CONTENT_TYPE), RagSegments.CONTENT_TYPE);
            contentId = require(s.metadata().getLong(RagSegments.CONTENT_ID), RagSegments.CONTENT_ID);
            Integer index = require(s.metadata().getInteger(RagSegments.CHUNK_INDEX), RagSegments.CHUNK_INDEX);
            Embedding e = embeddings.get(i);
            repository.insertChunk(tenantId, type, contentId, s.metadata().getLong(RagSegments.PARENT_CHUNK_ID), index,
                    s.text(), e == null ? null : VectorLiterals.toLiteral(e.vector()));
        }
        // Deterministic ids chunk:{dbId}: one re-query per content unit (single-content batches).
        Map<String, Long> idByPosition = new HashMap<>();
        for (DocumentChunk c : repository.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(
                tenantId, ContentType.valueOf(type), contentId)) {
            idByPosition.put(c.getParentChunkId() + "/" + c.getChunkIndex(), c.getId());
        }
        List<String> ids = new ArrayList<>(segments.size());
        for (TextSegment s : segments) {
            Long id = idByPosition.get(s.metadata().getLong(RagSegments.PARENT_CHUNK_ID) + "/"
                    + s.metadata().getInteger(RagSegments.CHUNK_INDEX));
            ids.add(id != null ? RagSegments.chunkId(id) : null);
        }
        return ids;
    }

    @Override
    public void addAll(List<String> ids, List<Embedding> embeddings, List<TextSegment> segments) {
        addAll(embeddings, segments);
    }

    @Override
    public String add(Embedding embedding, TextSegment segment) {
        return addAll(java.util.Collections.singletonList(embedding), List.of(segment)).get(0);
    }

    @Override
    public String add(Embedding embedding) {
        throw new UnsupportedOperationException("document_chunk rows need a segment");
    }

    @Override
    public void add(String id, Embedding embedding) {
        throw new UnsupportedOperationException("document_chunk rows need a segment");
    }

    @Override
    public List<String> addAll(List<Embedding> embeddings) {
        throw new UnsupportedOperationException("document_chunk rows need segments");
    }

    @Override
    public void remove(String id) {
        if (id == null || !id.startsWith("chunk:")) {
            throw new IllegalArgumentException("not a document_chunk id: " + id);
        }
        repository.deleteById(Long.parseLong(id.substring("chunk:".length())));
    }

    @Override
    public void removeAll(Collection<String> ids) {
        ids.forEach(this::remove);
    }

    @Override
    public void removeAll(Filter filter) {
        throw new UnsupportedOperationException("filtered delete is not supported; use removeContent");
    }

    /** Admin purge of the whole table (Principle 18: explicit, never reachable from retrieval). */
    @Override
    public void removeAll() {
        log.warn("Purging every document_chunk row (admin reindex)");
        repository.deleteAllChunks();
    }

    private static <T> T require(T value, String key) {
        if (value == null) {
            throw new IllegalArgumentException("document_chunk segment is missing metadata '" + key + "'");
        }
        return value;
    }
}
