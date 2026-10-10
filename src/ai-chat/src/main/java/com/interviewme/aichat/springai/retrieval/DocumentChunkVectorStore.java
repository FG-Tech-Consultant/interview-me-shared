package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.springai.embedding.NomicPrefix;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Spec 053 S-020/S-021 (C6/C7) — a {@link VectorStore} over the existing
 * {@code document_chunk} table (parent-child chunks). Every operation dispatches to an
 * existing {@link DocumentChunkRepository} method.
 *
 * <ul>
 *   <li>{@link #add}: child (or single) chunks. Each is embedded as
 *       {@code "search_document: " + text}; an embedding failure, or no embedding model, stores
 *       the chunk WITHOUT a vector (it stays reachable through the BM25 lane), exactly as
 *       {@code ChunkingService} did on main. Parents go through {@link #addParent} instead.</li>
 *   <li>{@link #addParent}: a parent chunk is context, not a retrieval target: stored with a
 *       NULL embedding, and its database id is returned for the children's
 *       {@code parent_chunk_id} (insert-then-requery, as on main).</li>
 *   <li>{@link #similaritySearch}: {@code tenant_id ==} is mandatory; the SQL excludes
 *       JOB_POSTING. There is no per-type chunk query, so a type restriction is rejected.</li>
 * </ul>
 */
@Component
@Slf4j
public class DocumentChunkVectorStore implements VectorStore {

    private final DocumentChunkRepository repository;
    private final QueryEmbedder embedder;

    public DocumentChunkVectorStore(DocumentChunkRepository repository, QueryEmbedder embedder) {
        this.repository = repository;
        this.embedder = embedder;
    }

    public boolean canEmbed() {
        return embedder.available();
    }

    @Override
    public void add(List<Document> documents) {
        for (Document d : documents) {
            Coordinates c = coordinates(d);
            Integer index = RagDocuments.intMeta(d, RagDocuments.CHUNK_INDEX);
            Long parentId = RagDocuments.longMeta(d, RagDocuments.PARENT_CHUNK_ID);
            repository.insertChunk(c.tenantId, c.type, c.contentId, parentId, index == null ? 0 : index, d.getText(),
                    embedOrNull(d.getText()));
        }
    }

    /** Stores a parent chunk (no embedding) and returns its database id (null if not found back). */
    @Nullable
    public Long addParent(Document parent) {
        Coordinates c = coordinates(parent);
        Integer boxed = RagDocuments.intMeta(parent, RagDocuments.CHUNK_INDEX);
        int index = boxed == null ? 0 : boxed;
        repository.insertChunk(c.tenantId, c.type, c.contentId, null, index, parent.getText(), null);
        return repository.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(c.tenantId,
                        ContentType.valueOf(c.type), c.contentId).stream()
                .filter(ch -> ch.getChunkIndex() == index && ch.getParentChunkId() == null)
                .map(DocumentChunk::getId)
                .findFirst()
                .orElse(null);
    }

    @Override
    public void delete(List<String> idList) {
        for (String id : idList) {
            String[] p = id.split(":");
            if (p.length != 2 || !"chunk".equals(p[0])) {
                throw new IllegalArgumentException("Not a stored chunk id (chunk:{dbId}): " + id);
            }
            repository.deleteById(Long.parseLong(p[1]));
        }
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        FilterExpressionTranslator.Scope scope = FilterExpressionTranslator.translate(filterExpression);
        if (scope.includeTypes() == null || scope.includeTypes().size() != 1 || scope.contentId() == null) {
            throw new UnsupportedOperationException("Chunk delete needs tenant_id, one content_type and content_id");
        }
        repository.deleteByTenantIdAndContentTypeAndContentId(scope.tenantId(),
                scope.includeTypes().iterator().next().name(), scope.contentId());
    }

    /** Admin "reindex all": the destructive first half (delete every tenant's chunks). */
    public void purgeAll() {
        repository.deleteAllChunks();
    }

    @Override
    public List<Document> similaritySearch(SearchRequest request) {
        FilterExpressionTranslator.Scope scope = FilterExpressionTranslator.translate(request.getFilterExpression());
        if (scope.typeRestricted()) {
            throw new UnsupportedOperationException("document_chunk has no per-type vector query");
        }
        String text = request.getQuery();
        String prefixed = text.startsWith(NomicPrefix.DOCUMENT) ? text : NomicPrefix.query(text);
        float[] queryVector = embedder.vectorFor(prefixed);
        List<DocumentChunk> rows = repository.findByVectorSimilarity(scope.tenantId(),
                EmbeddingService.floatArrayToString(queryVector), request.getTopK(), request.getSimilarityThreshold());
        List<Document> out = new ArrayList<>(rows.size());
        for (DocumentChunk c : rows) out.add(RagDocuments.fromChunk(c, VectorMath.cosine(queryVector, c.getEmbedding())));
        return out;
    }

    /** Text of chunk {@code id} (parent expansion). */
    public Optional<String> chunkText(Long id) {
        return repository.findById(id).map(DocumentChunk::getChunkText);
    }

    @Nullable
    private String embedOrNull(String text) {
        if (!embedder.available()) {
            return null;
        }
        try {
            return EmbeddingService.floatArrayToString(embedder.model().embed(NomicPrefix.document(text)));
        } catch (Exception e) {
            log.warn("Embedding generation failed for chunk: {}", e.getMessage());
            return null;
        }
    }

    private record Coordinates(long tenantId, String type, long contentId) {
    }

    private static Coordinates coordinates(Document d) {
        Long tenantId = RagDocuments.longMeta(d, RagDocuments.TENANT_ID);
        Long contentId = RagDocuments.longMeta(d, RagDocuments.CONTENT_ID);
        Object type = d.getMetadata().get(RagDocuments.CONTENT_TYPE);
        if (tenantId == null) {
            throw new MissingTenantFilterException("Chunk " + d.getId() + " has no tenant_id metadata");
        }
        if (contentId == null || type == null) {
            throw new IllegalArgumentException("Chunk " + d.getId() + " needs content_type and content_id metadata");
        }
        return new Coordinates(tenantId, String.valueOf(type), contentId);
    }
}
