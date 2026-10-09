package com.interviewme.contract.support;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.springai.rag.RagTestKit;
import com.interviewme.contract.ContractCorpus;
import com.interviewme.contract.ContractEmbeddings;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 C-010 — PER-BRANCH fixture (owner on the impl branches: WP-RAG).
 *
 * <p>{@code impl/spring-ai}: the real {@link RagService} facade over the Spring AI pipeline
 * ({@code SpringAiRagPipeline}: {@code VectorStore} adapters, BM25 + vector
 * {@code DocumentRetriever}s, RRF joiner, re-rank post-processor, augmenter), wired by
 * {@link RagTestKit}, over in-memory stores. The embedding model is the contract toy
 * embedding; every LLM side-call goes to a chat model that is down.
 *
 * <p>The fake
 * repositories emulate what the SQL does on PostgreSQL — tenant filter, JOB_POSTING
 * exclusion, cosine threshold + top-K for the vector lanes, OR-of-terms for the lexical
 * lanes — with Java over {@link ContractCorpus} and {@link ContractEmbeddings}. On the
 * impl branches the framework store/retriever adapters run over the same fakes, so their
 * filter translation is exercised; only the SQL itself is not.
 *
 * <p>Fixed environment on every branch: default {@code ai.*} settings (top-K 10,
 * threshold 0.25, rerank on, HyDE / multi-query / compression off), Graph RAG contributes
 * nothing, and the re-rank LLM is UNAVAILABLE (every LLM call fails), so a re-ranking
 * strategy must fall back to the fused order.
 *
 * <p>The public API (method names and signatures) is part of the contract.
 */
public final class RagFixtures {

    private RagFixtures() {
    }

    /** {@link RagService} over stores holding {@code corpus} (each doc as a content row AND a chunk). */
    public static RagService ragService(ContractCorpus corpus) {
        List<ContentEmbedding> contents = new ArrayList<>();
        List<DocumentChunk> chunks = new ArrayList<>();
        for (ContractCorpus.Doc d : corpus.docs()) {
            String vector = EmbeddingService.floatArrayToString(ContractEmbeddings.embed(d.text()));
            ContentEmbedding ce = new ContentEmbedding();
            ce.setId(d.id());
            ce.setTenantId(d.tenantId());
            ce.setContentType(d.type());
            ce.setContentId(d.contentId());
            ce.setContentText(d.text());
            ce.setEmbedding(vector);
            contents.add(ce);
            DocumentChunk c = new DocumentChunk();
            c.setId(d.id());
            c.setTenantId(d.tenantId());
            c.setContentType(d.type());
            c.setContentId(d.contentId());
            c.setChunkIndex(0);
            c.setChunkText(d.text());
            c.setEmbedding(vector);
            chunks.add(c);
        }

        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        when(ceRepo.findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenAnswer(inv ->
                vectorSearch(contents, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                        ContentEmbedding::getTenantId, ContentEmbedding::getContentType, ContentEmbedding::getEmbedding,
                        ContentEmbedding::getId));

        DocumentChunkRepository chunkRepo = mock(DocumentChunkRepository.class);
        when(chunkRepo.findByVectorSimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenAnswer(inv ->
                vectorSearch(chunks, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3),
                        DocumentChunk::getTenantId, DocumentChunk::getContentType, DocumentChunk::getEmbedding,
                        DocumentChunk::getId));
        when(chunkRepo.findByBm25(anyLong(), anyString(), anyInt())).thenAnswer(inv ->
                lexicalSearch(chunks, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        DocumentChunk::getTenantId, DocumentChunk::getContentType, DocumentChunk::getChunkText,
                        DocumentChunk::getId));
        when(chunkRepo.findContentEmbeddingByBm25(anyLong(), anyString(), anyInt())).thenAnswer(inv ->
                toRows(lexicalSearch(contents, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        ContentEmbedding::getTenantId, ContentEmbedding::getContentType, ContentEmbedding::getContentText,
                        ContentEmbedding::getId)));
        when(chunkRepo.findById(anyLong())).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            return chunks.stream().filter(c -> c.getId() == id).findFirst();
        });
        return build(ceRepo, chunkRepo);
    }

    /**
     * {@link RagService} whose four hybrid lanes return exactly {@code lanes} (in their
     * given order, truncated to the requested top-K) for {@code tenantId}, and nothing for
     * any other tenant.
     */
    public static RagService ragServiceWithLanes(long tenantId, ContractCorpus.Lanes lanes) {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        when(ceRepo.findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenAnswer(inv ->
                (long) inv.getArgument(0) == tenantId
                        ? limit(lanes.vectorContents(), inv.getArgument(2)).stream().map(h -> contentRow(tenantId, h)).toList()
                        : List.of());

        DocumentChunkRepository chunkRepo = mock(DocumentChunkRepository.class);
        when(chunkRepo.findByVectorSimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenAnswer(inv ->
                (long) inv.getArgument(0) == tenantId
                        ? limit(lanes.vectorChunks(), inv.getArgument(2)).stream().map(h -> chunkRow(tenantId, h)).toList()
                        : List.of());
        when(chunkRepo.findByBm25(anyLong(), anyString(), anyInt())).thenAnswer(inv ->
                (long) inv.getArgument(0) == tenantId
                        ? limit(lanes.lexicalChunks(), inv.getArgument(2)).stream().map(h -> chunkRow(tenantId, h)).toList()
                        : List.of());
        when(chunkRepo.findContentEmbeddingByBm25(anyLong(), anyString(), anyInt())).thenAnswer(inv ->
                (long) inv.getArgument(0) == tenantId
                        ? toRows(limit(lanes.lexicalContents(), inv.getArgument(2)).stream()
                                .map(h -> contentRow(tenantId, h)).toList())
                        : List.of());
        when(chunkRepo.findById(anyLong())).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            List<ContractCorpus.LaneHit> all = new ArrayList<>(lanes.parentChunks());
            all.addAll(lanes.lexicalChunks());
            all.addAll(lanes.vectorChunks());
            return all.stream().filter(h -> h.id() == id).findFirst().map(h -> chunkRow(tenantId, h));
        });
        return build(ceRepo, chunkRepo);
    }

    // ── wiring ──────────────────────────────────────────────────────────────

    private static RagService build(ContentEmbeddingRepository ceRepo, DocumentChunkRepository chunkRepo) {
        AiProperties props = new AiProperties();
        props.setDefaultProvider("contract");

        EmbeddingModel embeddings = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                List<Embedding> out = new ArrayList<>();
                List<String> inputs = request.getInstructions();
                for (int i = 0; i < inputs.size(); i++) {
                    out.add(new Embedding(ContractEmbeddings.embed(inputs.get(i)), i));
                }
                return new EmbeddingResponse(out);
            }

            @Override
            public float[] embed(Document document) {
                return ContractEmbeddings.embed(document.getText());
            }
        };

        // The LLM is down for every RAG side-call (rerank, HyDE, multi-query, compression).
        return new RagTestKit(ceRepo, chunkRepo, embeddings, RagTestKit.ScriptedChatModel.failing(), props)
                .ragService();
    }

    // ── in-memory SQL emulation ─────────────────────────────────────────────

    private record Scored<T>(T row, double score, long id) {
    }

    private static <T> List<T> vectorSearch(List<T> rows, long tenantId, String queryVector, int topK, double threshold,
                                            java.util.function.Function<T, Long> tenant,
                                            java.util.function.Function<T, ContentType> type,
                                            java.util.function.Function<T, String> vector,
                                            java.util.function.Function<T, Long> id) {
        float[] q = ContractEmbeddings.parseVector(queryVector);
        return rows.stream()
                .filter(r -> tenant.apply(r) == tenantId)
                .filter(r -> type.apply(r) != ContentType.JOB_POSTING)
                .filter(r -> vector.apply(r) != null)
                .map(r -> new Scored<>(r, ContractEmbeddings.cosine(q, ContractEmbeddings.parseVector(vector.apply(r))), id.apply(r)))
                .filter(s -> s.score() > threshold)
                .sorted(Comparator.comparingDouble((Scored<T> s) -> s.score()).reversed()
                        .thenComparingLong(Scored::id))
                .limit(topK)
                .map(Scored::row)
                .toList();
    }

    private static <T> List<T> lexicalSearch(List<T> rows, long tenantId, String query, int topK,
                                             java.util.function.Function<T, Long> tenant,
                                             java.util.function.Function<T, ContentType> type,
                                             java.util.function.Function<T, String> text,
                                             java.util.function.Function<T, Long> id) {
        return rows.stream()
                .filter(r -> tenant.apply(r) == tenantId)
                .filter(r -> type.apply(r) != ContentType.JOB_POSTING)
                .map(r -> new Scored<>(r, ContractEmbeddings.lexicalOverlap(query, text.apply(r)), id.apply(r)))
                .filter(s -> s.score() > 0)
                .sorted(Comparator.comparingDouble((Scored<T> s) -> s.score()).reversed()
                        .thenComparingLong(Scored::id))
                .limit(topK)
                .map(Scored::row)
                .toList();
    }

    /** Shape of {@code findContentEmbeddingByBm25}: [id, tenant_id, content_type, content_id, content_text]. */
    private static List<Object[]> toRows(List<ContentEmbedding> contents) {
        List<Object[]> rows = new ArrayList<>();
        for (ContentEmbedding ce : contents) {
            rows.add(new Object[]{ce.getId(), ce.getTenantId(), ce.getContentType().name(), ce.getContentId(),
                    ce.getContentText()});
        }
        return rows;
    }

    private static List<ContractCorpus.LaneHit> limit(List<ContractCorpus.LaneHit> hits, int topK) {
        return hits.stream().limit(topK).toList();
    }

    private static ContentEmbedding contentRow(long tenantId, ContractCorpus.LaneHit h) {
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(h.id());
        ce.setTenantId(tenantId);
        ce.setContentType(h.type());
        ce.setContentId(h.contentId());
        ce.setContentText(h.text());
        return ce;
    }

    private static DocumentChunk chunkRow(long tenantId, ContractCorpus.LaneHit h) {
        DocumentChunk c = new DocumentChunk();
        c.setId(h.id());
        c.setTenantId(tenantId);
        c.setContentType(h.type());
        c.setContentId(h.contentId());
        c.setParentChunkId(h.parentChunkId());
        c.setChunkText(h.text());
        return c;
    }
}
