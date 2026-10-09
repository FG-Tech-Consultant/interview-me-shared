package com.interviewme.aichat.springai.retrieval;

import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.join.DocumentJoiner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-022 (C8) — Reciprocal Rank Fusion as a {@link DocumentJoiner}. Spring AI ships
 * only {@code ConcatenationDocumentJoiner} (dedup by id, no scoring), so RRF is custom on this
 * branch.
 *
 * <p>Per query, a lane-tagged list (from {@link HybridDocumentRetriever}) is fused with
 * {@code score = Σ 1/(k + rank)} over its lexical and vector ranks, {@code k = 60}, keyed by
 * document id ({@code chunk:{id}} / {@code ce:..}). Ties keep first-seen order — lexical
 * before vector, chunks before content rows, in rank order — which is main's stable sort
 * over its insertion-ordered map (pinned by {@code HybridRrfOrderContractTest}). The fused
 * list is cut to the query's {@link RagQueryContext#FUSED_K}. A list without lane tags (the
 * HyDE content lane) is appended as is.
 *
 * <p>Queries are processed in the map's iteration order (pass a {@link LinkedHashMap} to keep
 * the multi-query expansion order); the per-query results are concatenated. Source-level
 * dedup happens in {@link ParentExpansionPostProcessor}.
 */
public class RrfDocumentJoiner implements DocumentJoiner {

    public static final int RRF_K = 60;

    private final int defaultFusedK;

    public RrfDocumentJoiner(int defaultFusedK) {
        this.defaultFusedK = defaultFusedK;
    }

    @Override
    public List<Document> join(Map<Query, List<List<Document>>> documentsForQuery) {
        List<Document> out = new ArrayList<>();
        for (Map.Entry<Query, List<List<Document>>> e : documentsForQuery.entrySet()) {
            int fusedK = RagQueryContext.fusedK(e.getKey(), defaultFusedK);
            for (List<Document> docs : e.getValue()) {
                if (docs.stream().anyMatch(d -> d.getMetadata().containsKey(RagDocuments.LANE))) {
                    List<Document> fused = fuse(docs);
                    out.addAll(fused.size() > fusedK ? fused.subList(0, fusedK) : fused);
                } else {
                    out.addAll(docs);
                }
            }
        }
        return out;
    }

    /** RRF over one lane-tagged list; result carries {@code bm25_rank} / {@code vector_rank} and the score. */
    public static List<Document> fuse(List<Document> laneTagged) {
        Map<String, Document> first = new LinkedHashMap<>();
        Map<String, Integer> bm25 = new HashMap<>();
        Map<String, Integer> vector = new HashMap<>();
        for (Document d : laneTagged) {
            first.putIfAbsent(d.getId(), d);
            Integer rank = RagDocuments.intMeta(d, RagDocuments.LANE_RANK);
            if (rank == null) continue;
            if (RagDocuments.LANE_LEXICAL.equals(d.getMetadata().get(RagDocuments.LANE))) {
                bm25.put(d.getId(), rank);
            } else {
                vector.put(d.getId(), rank);
            }
        }
        List<Document> fused = new ArrayList<>(first.size());
        for (Map.Entry<String, Document> e : first.entrySet()) {
            Integer b = bm25.get(e.getKey());
            Integer v = vector.get(e.getKey());
            double score = 0;
            if (b != null) score += 1.0 / (RRF_K + b);
            if (v != null) score += 1.0 / (RRF_K + v);
            Map<String, Object> md = new HashMap<>(e.getValue().getMetadata());
            md.remove(RagDocuments.LANE);
            md.remove(RagDocuments.LANE_RANK);
            if (b != null) md.put(RagDocuments.BM25_RANK, b);
            if (v != null) md.put(RagDocuments.VECTOR_RANK, v);
            fused.add(Document.builder().id(e.getValue().getId()).text(e.getValue().getText()).metadata(md)
                    .score(score).build());
        }
        // List.sort is stable: equal scores keep first-seen (lane) order.
        fused.sort((a, b) -> Double.compare(b.getScore(), a.getScore()));
        return fused;
    }
}
