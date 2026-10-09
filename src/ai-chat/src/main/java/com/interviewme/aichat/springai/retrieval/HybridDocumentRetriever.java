package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.embedding.NomicPrefix;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-022 (C8) — the four hybrid lanes behind ONE {@link DocumentRetriever}:
 * lexical chunks, lexical content rows ({@link Bm25DocumentRetriever} x2), vector chunks and
 * vector content rows (stock {@link VectorStoreDocumentRetriever} x2 over the store adapters,
 * filter {@code tenant_id == t && content_type != 'JOB_POSTING'}).
 *
 * <p>{@code RetrievalAugmentationAdvisor} accepts a single retriever and its stock joiner only
 * concatenates, so this retriever returns one lane-tagged list
 * ({@link RagDocuments#LANE} / {@link RagDocuments#LANE_RANK}), in lane order, and
 * {@link RrfDocumentJoiner} fuses it.
 *
 * <p>Same over-fetch ({@code fusedK * 3}) and the same trace as main's
 * {@code HybridRetrievalService}: the query is embedded once up front (timed as the
 * {@code embedding} stage; both stores then reuse that vector through {@link QueryEmbedder}),
 * {@code lexical} / {@code vector} stage times accumulate, and the raw lanes are recorded when
 * the query carries the turn's {@link RagTrace}. An embedding failure skips the vector lanes;
 * no embedding model skips them and their stages.
 */
@Component
@Slf4j
public class HybridDocumentRetriever implements DocumentRetriever {

    private final Bm25DocumentRetriever lexicalChunks;
    private final Bm25DocumentRetriever lexicalContents;
    private final DocumentChunkVectorStore chunkStore;
    private final ContentEmbeddingVectorStore contentStore;
    private final QueryEmbedder embedder;
    private final AiProperties aiProperties;

    public HybridDocumentRetriever(DocumentChunkRepository chunkRepository,
                                   DocumentChunkVectorStore chunkStore,
                                   ContentEmbeddingVectorStore contentStore,
                                   QueryEmbedder embedder,
                                   AiProperties aiProperties) {
        int defaultFusedK = aiProperties.getEmbedding().getTopK();
        this.lexicalChunks = new Bm25DocumentRetriever(Bm25DocumentRetriever.Lane.CHUNK, chunkRepository, defaultFusedK);
        this.lexicalContents = new Bm25DocumentRetriever(Bm25DocumentRetriever.Lane.CONTENT, chunkRepository, defaultFusedK);
        this.chunkStore = chunkStore;
        this.contentStore = contentStore;
        this.embedder = embedder;
        this.aiProperties = aiProperties;
    }

    @Override
    public List<Document> retrieve(Query query) {
        long tenantId = RagQueryContext.tenant(query);
        int fetchK = RagQueryContext.fusedK(query, aiProperties.getEmbedding().getTopK()) * 3;
        RagTrace trace = RagQueryContext.trace(query);

        long lexStart = System.nanoTime();
        List<Document> lexChunks = lexicalChunks.retrieve(query);
        List<Document> lexContents = lexicalContents.retrieve(query);
        if (trace != null) trace.accumulateStage("lexical", msSince(lexStart));

        List<Document> vecChunks = List.of();
        List<Document> vecContents = List.of();
        if (embedder.available()) {
            long embStart = System.nanoTime();
            boolean embedded = embedQuery(query.text());
            if (trace != null) trace.accumulateStage("embedding", msSince(embStart));
            long vecStart = System.nanoTime();
            if (embedded) {
                vecChunks = tag(vectorRetriever(chunkStore, tenantId, fetchK).retrieve(query));
                vecContents = tag(vectorRetriever(contentStore, tenantId, fetchK).retrieve(query));
            }
            if (trace != null) trace.accumulateStage("vector", msSince(vecStart));
        }

        if (trace != null) {
            List<Document> lexical = new ArrayList<>(lexChunks);
            lexical.addAll(lexContents);
            List<Document> vector = new ArrayList<>(vecChunks);
            vector.addAll(vecContents);
            trace.setLexicalResults(RagDocuments.toLaneHits(lexical));
            trace.setVectorResults(RagDocuments.toLaneHits(vector));
            trace.addFunnel("lexicalHits", lexical.size());
            trace.addFunnel("vectorHits", vector.size());
        }

        List<Document> out = new ArrayList<>(lexChunks.size() + lexContents.size() + vecChunks.size() + vecContents.size());
        out.addAll(lexChunks);
        out.addAll(lexContents);
        out.addAll(vecChunks);
        out.addAll(vecContents);
        log.info("Hybrid retrieval tenantId={} query='{}' bm25Chunks={} bm25Ce={} vecChunks={} vecCe={}",
                tenantId, truncate(query.text()), lexChunks.size(), lexContents.size(), vecChunks.size(),
                vecContents.size());
        return out;
    }

    private VectorStoreDocumentRetriever vectorRetriever(org.springframework.ai.vectorstore.VectorStore store,
                                                         long tenantId, int fetchK) {
        return VectorStoreDocumentRetriever.builder()
                .vectorStore(store)
                .topK(fetchK)
                .similarityThreshold(aiProperties.getEmbedding().getSimilarityThreshold())
                .filterExpression(TenantFilterExpressions.candidateChat(tenantId))
                .build();
    }

    private boolean embedQuery(String text) {
        try {
            embedder.embed(NomicPrefix.query(text));
            return true;
        } catch (Exception e) {
            log.warn("Query embedding generation failed: {}", e.getMessage());
            return false;
        }
    }

    private static List<Document> tag(List<Document> docs) {
        List<Document> out = new ArrayList<>(docs.size());
        for (int i = 0; i < docs.size(); i++) {
            out.add(RagDocuments.with(docs.get(i),
                    Map.of(RagDocuments.LANE, RagDocuments.LANE_VECTOR, RagDocuments.LANE_RANK, i + 1)));
        }
        return out;
    }

    private static long msSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
