package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.ParentExpansion;
import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.service.RetrievedDocument;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ContentAggregator;
import dev.langchain4j.rag.content.aggregator.ReRankingContentAggregator;
import dev.langchain4j.rag.content.aggregator.ReciprocalRankFuser;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.model.scoring.ScoringModel;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * Spec 053 L-022/L-025 (C8/C11) — the hybrid aggregation step: Reciprocal Rank Fusion of the four
 * lanes with LangChain4j's {@link ReciprocalRankFuser} (k = 60), main's post-steps (parent
 * expansion, {@code TYPE:contentId} dedup) and, for the re-ranking strategies, the stock
 * {@link ReRankingContentAggregator} driven by an LLM {@link ScoringModel}.
 *
 * <p>Tie-break parity: the fuser keeps first-seen order on equal scores (insertion-ordered map,
 * stable sort) and the router hands it the lanes in main's order — lexical chunks, lexical content
 * rows, vector chunks, vector content rows — so ties resolve exactly as on main.
 *
 * <p>Two shapes, as on main:
 * <ul>
 *   <li>{@link Mode#HYBRID} (one query): fuse → expand → first {@code 2·topK} → dedup → re-rank to
 *       {@code topK} (or keep the first {@code topK});</li>
 *   <li>{@link Mode#ADVANCED} (original + multi-query variants + HyDE passage): per query fuse →
 *       expand → first {@code topK}; queries concatenated in order with dedup (the HyDE lane is
 *       appended as-is); always re-ranked. Main did not fuse ACROSS queries, so neither does this.</li>
 * </ul>
 * Trace: lanes, funnels, the "lexical"/"embedding"/"vector" stages and "rerank".
 */
@Slf4j
public final class HybridContentAggregator implements ContentAggregator {

    public enum Mode { HYBRID, ADVANCED }

    static final int RRF_K = 60;

    private final Mode mode;
    private final boolean rerank;
    private final boolean topKFunnel;
    private final IntSupplier topK;
    private final DocumentChunkStore chunks;
    private final ScoringModel scoringModel;
    private final Function<String, String> providerLabel;
    private final java.util.function.Supplier<String> embeddingLabel;
    private final int lexicalLanes;

    /**
     * @param lexicalLanes  how many of the leading per-query lists are lexical (for the trace ranks)
     * @param topKFunnel    record main's "topK" funnel when not re-ranking (graph strategy)
     * @param providerLabel provider → "provider/model" label for the rerank stage
     */
    public HybridContentAggregator(Mode mode, boolean rerank, boolean topKFunnel, IntSupplier topK,
                                   DocumentChunkStore chunks, ScoringModel scoringModel,
                                   Function<String, String> providerLabel,
                                   java.util.function.Supplier<String> embeddingLabel, int lexicalLanes) {
        this.mode = mode;
        this.rerank = rerank || mode == Mode.ADVANCED;
        this.topKFunnel = topKFunnel;
        this.topK = topK;
        this.chunks = chunks;
        this.scoringModel = scoringModel;
        this.providerLabel = providerLabel;
        this.embeddingLabel = embeddingLabel;
        this.lexicalLanes = lexicalLanes;
    }

    @Override
    public List<Content> aggregate(Map<Query, Collection<List<Content>>> queryToContents) {
        RagRun run = RagRun.current();
        RagTrace trace = run != null ? run.trace() : new RagTrace();
        if (queryToContents.isEmpty()) {
            return List.of();
        }
        Query original = RagQueries.original(queryToContents.keySet());
        long tenantId = TenantFilters.tenantOf(original);
        int k = topK.getAsInt();

        recordLanes(run, trace);

        Map<Content, int[]> ranks = new HashMap<>();
        List<Content> candidates = mode == Mode.HYBRID
                ? hybridCandidates(queryToContents.get(original), tenantId, k, ranks)
                : advancedCandidates(queryToContents, tenantId, k, ranks);
        if (candidates.isEmpty()) {
            return List.of();
        }
        trace.setPreRerank(traceDocs(candidates, ranks));
        trace.addFunnel("fusedCandidates", candidates.size());

        List<Content> selected;
        if (rerank) {
            long t0 = System.nanoTime();
            Map<Query, Collection<List<Content>>> single = new LinkedHashMap<>();
            single.put(original, List.of(candidates));
            selected = ReRankingContentAggregator.builder()
                    .scoringModel(scoringModel)
                    .maxResults(k)
                    .build()
                    .aggregate(single);
            String provider = run != null ? run.rerankProvider() : null;
            trace.addStageLatency("rerank", (System.nanoTime() - t0) / 1_000_000,
                    providerLabel != null ? providerLabel.apply(provider) : provider);
            trace.setPostRerank(traceDocs(selected, ranks));
            trace.addFunnel("reranked", selected.size());
        } else {
            selected = candidates.stream().limit(k).toList();
            if (topKFunnel) {
                trace.addFunnel("topK", selected.size());
            }
        }
        log.info("Hybrid RAG mode={} queries={} candidates={} selected={} rerank={}", mode, queryToContents.size(),
                candidates.size(), selected.size(), rerank);
        return selected;
    }

    private List<Content> hybridCandidates(Collection<List<Content>> lanes, long tenantId, int k,
                                           Map<Content, int[]> ranks) {
        List<Content> fused = fuse(lanes, ranks);
        List<Content> expanded = ParentExpansion.expand(fused, tenantId, chunks);
        return ParentExpansion.dedupBySource(expanded.stream().limit(2L * k).toList());
    }

    private List<Content> advancedCandidates(Map<Query, Collection<List<Content>>> queryToContents, long tenantId,
                                             int k, Map<Content, int[]> ranks) {
        Map<String, Content> bySource = new LinkedHashMap<>();
        for (Query query : RagQueries.ordered(queryToContents.keySet())) {
            Collection<List<Content>> lanes = queryToContents.get(query);
            List<Content> perQuery;
            // Main kept the first-seen document object, whose lane ranks are those of the query
            // that contributed it (each query fused its own lanes; HyDE rows carry no ranks).
            Map<Content, int[]> queryRanks = new HashMap<>();
            if (RagQueries.isHyde(query)) {
                perQuery = new ArrayList<>();
                lanes.forEach(perQuery::addAll);
            } else {
                List<Content> fused = fuse(lanes, queryRanks);
                perQuery = ParentExpansion.expand(fused, tenantId, chunks).stream().limit(k).toList();
            }
            for (Content c : perQuery) {
                if (bySource.putIfAbsent(RagSegments.sourceKey(c.textSegment()), c) == null) {
                    Content key = Content.from(withoutParent(c));
                    int[] r = queryRanks.get(key);
                    if (r != null) {
                        ranks.put(key, r);
                    }
                }
            }
        }
        return new ArrayList<>(bySource.values());
    }

    /** RRF (stock fuser, k=60) + per-lane ranks for the trace (lexical lanes first). */
    private List<Content> fuse(Collection<List<Content>> lanes, Map<Content, int[]> ranks) {
        if (lanes == null || lanes.isEmpty()) {
            return List.of();
        }
        int laneIndex = 0;
        for (List<Content> lane : lanes) {
            boolean lexical = laneIndex++ < lexicalLanes;
            for (int i = 0; i < lane.size(); i++) {
                int[] r = ranks.computeIfAbsent(lane.get(i), x -> new int[2]);
                r[lexical ? 0 : 1] = i + 1;
            }
        }
        return ReciprocalRankFuser.fuse(lanes, RRF_K);
    }

    private static List<RetrievedDocument> traceDocs(List<Content> contents, Map<Content, int[]> ranks) {
        List<RetrievedDocument> out = new ArrayList<>(contents.size());
        for (Content c : contents) {
            RetrievedDocument d = RagSegments.toRetrievedDocument(c);
            int[] r = ranks.get(Content.from(withoutParent(c)));
            if (r != null) {
                if (r[0] > 0) d.addBm25Rank(r[0]);
                if (r[1] > 0) d.addVectorRank(r[1]);
                d.computeRrfScore(RRF_K);
            }
            out.add(d);
        }
        return out;
    }

    /** Rank keys were recorded before parent expansion added {@code parent_text}. */
    private static dev.langchain4j.data.segment.TextSegment withoutParent(Content c) {
        var s = c.textSegment();
        if (!s.metadata().containsKey(RagSegments.PARENT_TEXT)) {
            return s;
        }
        var m = s.metadata().copy();
        m.remove(RagSegments.PARENT_TEXT);
        return dev.langchain4j.data.segment.TextSegment.from(s.text(), m);
    }

    /** Main's {@code flushRetrievalStages} plus the lane lists recorded for the primary query. */
    private void recordLanes(RagRun run, RagTrace trace) {
        if (run == null) {
            return;
        }
        trace.setLexicalResults(run.lexical());
        trace.setVectorResults(run.vector());
        trace.addFunnel("lexicalHits", run.lexical().size());
        trace.addFunnel("vectorHits", run.vector().size());
        if (mode == Mode.ADVANCED) {
            trace.recordStageLatency("retrieval", (System.nanoTime() - run.retrievalStartNanos()) / 1_000_000);
        }
        trace.flushStage("lexical");
        trace.flushStage("embedding", embeddingLabel != null ? embeddingLabel.get() : null);
        trace.flushStage("vector");
    }
}
