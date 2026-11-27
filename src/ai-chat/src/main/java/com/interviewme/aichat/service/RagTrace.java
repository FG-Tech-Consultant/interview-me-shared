package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.service.GraphRagService.GraphContext;
import com.interviewme.aichat.service.HybridRetrievalService.RetrievedDocument;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Spec 043 — mutable collector threaded through the RAG pipeline. Each stage
 * records what it computed; {@link #toDto(boolean)} produces a {@link RagTraceDto}
 * that is either FULL (for the durable audit) or BOUNDED (truncated, for the
 * test-mode console response). All adders are null-safe no-ops so an untraced
 * code path (throwaway trace) costs almost nothing.
 */
public class RagTrace {

    // Bounded (UI) caps. Persistence keeps full content.
    private static final int SNIPPET_MAX = 300;
    private static final int HYDE_MAX = 1500;
    // Spec 045 — the bounded build is produced ONLY for the test-mode console
    // (toDto(true) when debug), so a generous cap lets the operator see the
    // COMPLETE final prompt (system + all guardrails + full context) untruncated.
    private static final int PROMPT_MAX = 200_000;
    private static final int COMPRESSION_MAX = 8_000;
    private static final int HISTORY_MSG_MAX = 2_000;
    private static final int LIST_MAX = 40;

    private String ref;
    private String strategy = "DEFAULT";
    private String resolvedPath;
    private boolean fallbackUsed;
    private String fallbackReason;
    private final List<String> multiQueryVariants = new ArrayList<>();
    private boolean hydeUsed;
    private String hydeText;
    private List<RetrievedDocument> vectorResults = new ArrayList<>();
    private List<RetrievedDocument> lexicalResults = new ArrayList<>();
    private List<RetrievedDocument> preRerank = new ArrayList<>();
    private List<RetrievedDocument> postRerank = new ArrayList<>();
    private GraphContext graph;
    private Integer compressionBefore;
    private Integer compressionAfter;
    private String compressionBeforeText;
    private String compressionAfterText;
    private final Map<String, Integer> funnel = new LinkedHashMap<>();
    private final Map<String, Long> stageLatencies = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();
    // Spec 057 — input-guard verdicts keyed by provider ("jev").
    private final Map<String, RagTraceDto.GuardVerdict> guard = new LinkedHashMap<>();

    // Spec 044 — live stage streaming. When a listener is attached (test-mode
    // streaming path only), each completed stage fires a StageEvent the moment
    // it finishes. Null on the default/blocking path → zero overhead.
    private transient Consumer<StageEvent> stageListener;
    private int stageOrdinal;
    private final Map<String, Long> stageAccum = new LinkedHashMap<>();

    // Final-call section (set by ChatService after the LLM returns).
    private List<LlmChatMessage> history = new ArrayList<>();
    private String finalPromptText;
    private String promptHash;
    private RagTraceDto.TokenBreakdown breakdown;
    private String provider;
    private String model;
    private Long latencyMs;
    private Integer inputTokens;
    private Integer outputTokens;
    private Integer totalTokens;
    private Integer estInputTokens;
    private boolean inputEstimated;
    private String answer;
    private CostEstimate cost;

    // whether the LAST bounded build truncated anything
    private boolean truncated;

    public void setRef(String ref) { this.ref = ref; }
    public void setStrategy(String s) { if (s != null) this.strategy = s; }
    public void setResolvedPath(String p) { this.resolvedPath = p; }
    public void markFallback(String reason) { this.fallbackUsed = true; this.fallbackReason = reason; }
    public void setMultiQueryVariants(List<String> v) { if (v != null) { multiQueryVariants.clear(); multiQueryVariants.addAll(v); } }
    public void setHyde(boolean used, String text) { this.hydeUsed = used; this.hydeText = text; }
    public void setVectorResults(List<RetrievedDocument> d) { if (d != null) this.vectorResults = new ArrayList<>(d); }
    public void setLexicalResults(List<RetrievedDocument> d) { if (d != null) this.lexicalResults = new ArrayList<>(d); }
    public void setPreRerank(List<RetrievedDocument> d) { if (d != null) this.preRerank = new ArrayList<>(d); }
    public void setPostRerank(List<RetrievedDocument> d) { if (d != null) this.postRerank = new ArrayList<>(d); }
    public void setGraph(GraphContext g) { this.graph = g; }
    public void setCompression(int before, int after, String beforeText, String afterText) {
        this.compressionBefore = before; this.compressionAfter = after;
        this.compressionBeforeText = beforeText; this.compressionAfterText = afterText;
    }
    public void addFunnel(String key, int count) { if (key != null) funnel.put(key, count); }
    public void addStageLatency(String key, long ms) { addStageLatency(key, ms, null); }

    /** Spec 044 — record a completed stage AND stream it (when a listener is attached). */
    public void addStageLatency(String key, long ms, String provider) {
        if (key == null) return;
        stageLatencies.put(key, ms);
        fireStage(key, ms, provider);
    }

    /** Spec 044 — record a latency WITHOUT streaming (umbrella/aggregate keys like "retrieval"). */
    public void recordStageLatency(String key, long ms) {
        if (key != null) stageLatencies.put(key, ms);
    }

    /** Spec 044 — sum a sub-stage across N invocations (e.g. multi-query fan-out) without streaming yet. */
    public void accumulateStage(String key, long ms) {
        if (key != null) stageAccum.merge(key, ms, Long::sum);
    }

    /** Spec 044 — flush an accumulated sub-stage into the trace and stream it once. */
    public void flushStage(String key) { flushStage(key, null); }
    public void flushStage(String key, String provider) {
        if (key == null) return;
        Long ms = stageAccum.remove(key);
        if (ms == null) return;
        stageLatencies.put(key, ms);
        fireStage(key, ms, provider);
    }

    /** Spec 044 — attach the live stage listener (streaming path only). */
    public void setStageListener(Consumer<StageEvent> listener) { this.stageListener = listener; }

    private void fireStage(String key, long ms, String provider) {
        Consumer<StageEvent> l = this.stageListener;
        if (l == null) return;
        try {
            l.accept(new StageEvent(key, labelFor(key), ms, stageOrdinal++, provider));
        } catch (Exception ignored) {
            // A broken/closed SSE sink must never break the pipeline.
        }
    }

    private static String labelFor(String key) {
        return switch (key) {
            case "multiQuery"  -> "multi-query expansion";
            case "hyde"        -> "HyDE";
            case "lexical"     -> "lexical (BM25)";
            case "embedding"   -> "query embedding";
            case "vector"      -> "vector (pgvector)";
            case "dedup"       -> "dedup";
            case "rerank"      -> "re-rank";
            case "graph"       -> "graph enrichment";
            case "compression" -> "contextual compression";
            case "llmAnswer"   -> "LLM answer";
            case "guardInput"  -> "input guard";
            case "guardOutput" -> "output guard";
            default            -> key;
        };
    }

    /** Spec 057 — record an input-guard verdict under {@code guard.<provider>}. */
    public void setGuardVerdict(String provider, RagTraceDto.GuardVerdict verdict) {
        if (provider != null && verdict != null) guard.put(provider, verdict);
    }
    public Map<String, RagTraceDto.GuardVerdict> getGuard() { return guard; }

    public void addWarning(String w) { if (w != null && !warnings.contains(w)) warnings.add(w); }

    public void setHistory(List<LlmChatMessage> h) { if (h != null) this.history = new ArrayList<>(h); }
    public void setFinalPrompt(String text, RagTraceDto.TokenBreakdown breakdown) { this.finalPromptText = text; this.breakdown = breakdown; }

    /**
     * Spec 050 — the prompt TEMPLATE revision behind this turn (see {@code PromptHash}).
     * Set independently of {@link #setFinalPrompt} because the template is known at
     * startup while the rendered prompt is only assembled after retrieval.
     */
    public void setPromptHash(String promptHash) { this.promptHash = promptHash; }
    public String getPromptHash() { return promptHash; }
    public void setLlm(String provider, String model, long latencyMs,
                       int inputTokens, int outputTokens, int totalTokens,
                       int estInputTokens, boolean inputEstimated, String answer) {
        this.provider = provider; this.model = model; this.latencyMs = latencyMs;
        this.inputTokens = inputTokens; this.outputTokens = outputTokens; this.totalTokens = totalTokens;
        this.estInputTokens = estInputTokens; this.inputEstimated = inputEstimated;
        this.answer = answer;
    }
    public void setCost(CostEstimate c) { this.cost = c; }

    public String getStrategy() { return strategy; }
    public boolean isFallbackUsed() { return fallbackUsed; }
    public String getFallbackReason() { return fallbackReason; }
    public String getResolvedPath() { return resolvedPath; }
    public List<String> getWarnings() { return warnings; }

    /** FULL DTO for durable persistence (no truncation). */
    public RagTraceDto toDto() { return toDto(false); }

    /**
     * @param bounded true → apply UI size caps (console response); false → full
     *                content (durable audit).
     */
    public RagTraceDto toDto(boolean bounded) {
        boolean priorTruncated = truncated;
        truncated = false; // recompute for THIS build
        RagTraceDto.FinalPrompt fp = finalPromptText == null && breakdown == null && promptHash == null ? null
            : new RagTraceDto.FinalPrompt(
                cap(finalPromptText, PROMPT_MAX, bounded),
                finalPromptText == null ? null : finalPromptText.length(),
                // tokens of the system prompt itself (system + context); the FULL
                // input estimate (incl. history) lives on llm.estInputTokens.
                breakdown == null ? null : nz(breakdown.system()) + nz(breakdown.context()),
                breakdown,
                promptHash);
        RagTraceDto.LlmMeta llm = (provider == null && model == null && answer == null) ? null
            : new RagTraceDto.LlmMeta(provider, model, latencyMs, inputTokens, outputTokens, totalTokens,
                estInputTokens, inputEstimated, answer);
        RagTraceDto.Graph g = graph == null ? null
            : new RagTraceDto.Graph(
                capList(new ArrayList<>(graph.mentionedSkills()), bounded),
                graph.relatedBySkill() == null ? List.of()
                    : capList(graph.relatedBySkill().values().stream()
                        .flatMap(List::stream).map(GraphRagService.RelatedSkill::name).distinct().toList(), bounded),
                capList(new ArrayList<>(graph.domains()), bounded));
        RagTraceDto.Compression comp = (compressionBefore == null && compressionAfter == null) ? null
            : new RagTraceDto.Compression(compressionBefore, compressionAfter,
                cap(compressionBeforeText, COMPRESSION_MAX, bounded),
                cap(compressionAfterText, COMPRESSION_MAX, bounded));
        RagTraceDto dto = new RagTraceDto(
            ref,
            strategy,
            resolvedPath,
            fallbackUsed,
            fallbackReason,
            capList(multiQueryVariants, bounded),
            hydeUsed,
            cap(hydeText, HYDE_MAX, bounded),
            docs(vectorResults, bounded),
            docs(lexicalResults, bounded),
            docs(preRerank, bounded),
            docs(postRerank, bounded),
            g,
            comp,
            historyDtos(bounded),
            fp,
            llm,
            cost,
            funnel.isEmpty() ? null : new LinkedHashMap<>(funnel),
            stageLatencies.isEmpty() ? null : new LinkedHashMap<>(stageLatencies),
            warnings.isEmpty() ? null : new ArrayList<>(warnings),
            truncated,
            guard.isEmpty() ? null : new LinkedHashMap<>(guard));
        if (!bounded) truncated = priorTruncated; // full build never sets the UI flag
        return dto;
    }

    private List<RagTraceDto.DocRef> docs(List<RetrievedDocument> src, boolean bounded) {
        if (src == null || src.isEmpty()) return List.of();
        List<RagTraceDto.DocRef> out = new ArrayList<>();
        int limit = bounded ? Math.min(src.size(), LIST_MAX) : src.size();
        if (bounded && src.size() > LIST_MAX) truncated = true;
        for (int i = 0; i < limit; i++) {
            RetrievedDocument d = src.get(i);
            out.add(new RagTraceDto.DocRef(
                d.getContentType(),
                d.getContentId(),
                cap(d.getText(), SNIPPET_MAX, bounded),
                d.getBm25Rank(),
                d.getVectorRank(),
                d.getRrfScore() == 0.0 ? null : d.getRrfScore(),
                null));
        }
        return out;
    }

    private List<RagTraceDto.HistoryMsg> historyDtos(boolean bounded) {
        if (history == null || history.isEmpty()) return List.of();
        List<RagTraceDto.HistoryMsg> out = new ArrayList<>();
        for (LlmChatMessage m : history) {
            out.add(new RagTraceDto.HistoryMsg(m.role(), cap(m.content(), HISTORY_MSG_MAX, bounded)));
        }
        return out;
    }

    private <T> List<T> capList(List<T> src, boolean bounded) {
        if (src == null || src.isEmpty()) return List.of();
        if (bounded && src.size() > LIST_MAX) { truncated = true; return new ArrayList<>(src.subList(0, LIST_MAX)); }
        return new ArrayList<>(src);
    }

    private String cap(String s, int max, boolean bounded) {
        if (s == null || !bounded || s.length() <= max) return s;
        truncated = true;
        return s.substring(0, max) + "…[+" + (s.length() - max) + "]";
    }

    private static int nz(Integer v) { return v == null ? 0 : v; }
}
