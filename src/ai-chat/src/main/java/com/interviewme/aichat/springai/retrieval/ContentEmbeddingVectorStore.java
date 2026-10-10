package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.springai.embedding.NomicPrefix;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Spec 053 S-020 (C7) — a {@link VectorStore} over the existing {@code content_embedding}
 * table (one row per content unit, HNSW index, {@code ON CONFLICT} upsert). No new table, no
 * migration: every operation dispatches to an existing {@link ContentEmbeddingRepository}
 * method, so the SQL (and its {@code tenant_id} / JOB_POSTING predicates) is main's.
 *
 * <ul>
 *   <li>{@link #add}: embeds {@code "search_document: " + text} and upserts by
 *       {@code (tenant_id, content_type, content_id)} from the metadata. An embedding failure
 *       propagates (as {@code EmbeddingService} did on main).</li>
 *   <li>{@link #similaritySearch}: the filter must carry {@code tenant_id ==}
 *       ({@link MissingTenantFilterException} otherwise). The query is embedded as
 *       {@code "search_query: " + text}, unless it already carries the document prefix (the
 *       HyDE passage is searched as a document). A type-less filter uses
 *       {@code findTopKBySimilarity}; {@code content_type ==} / {@code IN} loop
 *       {@code findTopKBySimilarityAndType} per type and merge by cosine score.</li>
 *   <li>{@link #delete(List)} takes {@code ce:{tenant}:{type}:{contentId}} ids;
 *       {@link #delete(Filter.Expression)} takes a tenant + type (+ content id) filter.
 *       Removing every row is only possible through the explicit admin {@link #purgeAll()}.</li>
 * </ul>
 */
@Component
@Slf4j
public class ContentEmbeddingVectorStore implements VectorStore {

    private final ContentEmbeddingRepository repository;
    private final QueryEmbedder embedder;

    public ContentEmbeddingVectorStore(ContentEmbeddingRepository repository, QueryEmbedder embedder) {
        this.repository = repository;
        this.embedder = embedder;
    }

    public boolean canEmbed() {
        return embedder.available();
    }

    @Override
    public void add(List<Document> documents) {
        if (!embedder.available()) {
            throw new IllegalStateException("No EmbeddingModel configured");
        }
        for (Document d : documents) {
            Long tenantId = RagDocuments.longMeta(d, RagDocuments.TENANT_ID);
            Long contentId = RagDocuments.longMeta(d, RagDocuments.CONTENT_ID);
            if (tenantId == null) {
                throw new MissingTenantFilterException("Document " + d.getId() + " has no tenant_id metadata");
            }
            if (contentId == null || d.getMetadata().get(RagDocuments.CONTENT_TYPE) == null) {
                throw new IllegalArgumentException("Document " + d.getId() + " needs content_type and content_id metadata");
            }
            float[] vector = embedder.model().embed(NomicPrefix.document(d.getText()));
            repository.upsertEmbedding(tenantId, RagDocuments.type(d), contentId, d.getText(),
                    EmbeddingService.floatArrayToString(vector));
        }
    }

    @Override
    public void delete(List<String> idList) {
        for (String id : idList) {
            String[] p = id.split(":");
            if (p.length != 4 || !"ce".equals(p[0])) {
                throw new IllegalArgumentException("Not a content_embedding id (ce:{tenant}:{type}:{contentId}): " + id);
            }
            repository.deleteByTenantIdAndContentTypeAndContentId(Long.parseLong(p[1]), ContentType.valueOf(p[2]),
                    Long.parseLong(p[3]));
        }
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        FilterExpressionTranslator.Scope scope = FilterExpressionTranslator.translate(filterExpression);
        if (scope.includeTypes() == null || scope.includeTypes().size() != 1) {
            throw new UnsupportedOperationException("Delete needs exactly one content_type: " + filterExpression);
        }
        ContentType type = scope.includeTypes().iterator().next();
        if (scope.contentId() != null) {
            repository.deleteByTenantIdAndContentTypeAndContentId(scope.tenantId(), type, scope.contentId());
        } else {
            repository.deleteByTenantIdAndContentType(scope.tenantId(), type);
        }
    }

    /** Admin "reindex all": the destructive first half (delete every tenant's rows). */
    public void purgeAll() {
        repository.deleteAllEmbeddings();
    }

    @Override
    public List<Document> similaritySearch(SearchRequest request) {
        FilterExpressionTranslator.Scope scope = FilterExpressionTranslator.translate(request.getFilterExpression());
        String text = request.getQuery();
        String prefixed = text.startsWith(NomicPrefix.DOCUMENT) ? text : NomicPrefix.query(text);
        float[] queryVector = embedder.vectorFor(prefixed);
        String literal = EmbeddingService.floatArrayToString(queryVector);
        double threshold = request.getSimilarityThreshold();
        int topK = request.getTopK();

        List<ContentEmbedding> rows;
        if (!scope.typeRestricted()) {
            rows = repository.findTopKBySimilarity(scope.tenantId(), literal, topK, threshold);
        } else if (scope.includeTypes().size() == 1) {
            rows = repository.findTopKBySimilarityAndType(scope.tenantId(), literal,
                    scope.includeTypes().iterator().next().name(), topK, threshold);
        } else {
            return mergeByScore(scope, literal, queryVector, topK, threshold);
        }
        List<Document> out = new ArrayList<>(rows.size());
        for (ContentEmbedding ce : rows) out.add(RagDocuments.fromContent(ce, score(queryVector, ce)));
        return out;
    }

    private List<Document> mergeByScore(FilterExpressionTranslator.Scope scope, String literal, float[] queryVector,
                                        int topK, double threshold) {
        List<Document> all = new ArrayList<>();
        for (ContentType type : scope.includeTypes()) {
            for (ContentEmbedding ce : repository.findTopKBySimilarityAndType(scope.tenantId(), literal, type.name(),
                    topK, threshold)) {
                all.add(RagDocuments.fromContent(ce, score(queryVector, ce)));
            }
        }
        // Stable: equal (or unknown) scores keep the per-type order of the IN list.
        all.sort(Comparator.comparingDouble((Document d) -> d.getScore() == null ? 0.0 : d.getScore()).reversed());
        return all.size() > topK ? new ArrayList<>(all.subList(0, topK)) : all;
    }

    private static Double score(float[] query, ContentEmbedding ce) {
        return VectorMath.cosine(query, ce.getEmbedding());
    }
}
