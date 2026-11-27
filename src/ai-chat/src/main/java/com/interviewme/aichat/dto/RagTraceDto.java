package com.interviewme.aichat.dto;

import java.util.List;
import java.util.Map;

/**
 * Spec 043 — the API/persistence shape of a RAG pipeline trace. Built from the
 * mutable {@code RagTrace} collector with per-field truncation (see builder in
 * {@code RagTrace#toDto}). Returned to the test-mode console only when
 * {@code ChatRequest.debug==true}; always serialized into {@code rag_audit.trace}.
 */
public record RagTraceDto(
    String ref,
    String strategy,
    String resolvedPath,
    boolean fallbackUsed,
    String fallbackReason,
    List<String> multiQueryVariants,
    boolean hydeUsed,
    String hydeText,
    List<DocRef> vectorResults,
    List<DocRef> lexicalResults,
    List<DocRef> preRerank,
    List<DocRef> postRerank,
    Graph graph,
    Compression compression,
    List<HistoryMsg> history,
    FinalPrompt finalPrompt,
    LlmMeta llm,
    CostEstimate cost,
    Map<String, Integer> funnel,
    Map<String, Long> stageLatencies,
    List<String> warnings,
    boolean truncated,
    /**
     * Spec 057 — input-guard verdicts keyed by provider (today only {@code "jev"}). Frozen
     * contract read by the AI dashboard from {@code rag_audit.trace->'guard'}. Null when no
     * guard ran on this turn.
     */
    Map<String, GuardVerdict> guard
) {

    /** Pre-Spec 057 constructor (no guard section). */
    public RagTraceDto(String ref, String strategy, String resolvedPath, boolean fallbackUsed, String fallbackReason,
                       List<String> multiQueryVariants, boolean hydeUsed, String hydeText,
                       List<DocRef> vectorResults, List<DocRef> lexicalResults, List<DocRef> preRerank,
                       List<DocRef> postRerank, Graph graph, Compression compression, List<HistoryMsg> history,
                       FinalPrompt finalPrompt, LlmMeta llm, CostEstimate cost, Map<String, Integer> funnel,
                       Map<String, Long> stageLatencies, List<String> warnings, boolean truncated) {
        this(ref, strategy, resolvedPath, fallbackUsed, fallbackReason, multiQueryVariants, hydeUsed, hydeText,
            vectorResults, lexicalResults, preRerank, postRerank, graph, compression, history, finalPrompt, llm,
            cost, funnel, stageLatencies, warnings, truncated, null);
    }

    /**
     * Spec 057 — one guard verdict
     * {@code {verdict: allow|flag|block|unavailable, score, label, latencyMs, enforced, reason}};
     * Spec 059 adds (nullable) {@code signals} (probability per Jev question), {@code reasons} (decision-table
     * rows that fired) and {@code model}. Keys: {@code jev} (input, before retrieval) and {@code jevOutput}
     * (the LLM reply). {@code enforced=true} only when enforcement was requested AND the verdict was
     * {@code block}: on input the LLM was not called, on output the reply was replaced by the scope refusal.
     */
    public record GuardVerdict(String verdict, Double score, String label, Long latencyMs,
                               boolean enforced, String reason, Map<String, Double> signals,
                               List<String> reasons, String model) {
        /** Spec 057 shape. */
        public GuardVerdict(String verdict, Double score, String label, Long latencyMs,
                            boolean enforced, String reason) {
            this(verdict, score, label, latencyMs, enforced, reason, null, null, null);
        }
    }

    /** One retrieved candidate with its per-lane scores (nulls when N/A). */
    public record DocRef(
        String type,
        Long id,
        String snippet,
        Integer bm25Rank,
        Integer vectorRank,
        Double rrfScore,
        Double rerankScore
    ) {}

    public record Graph(
        List<String> mentionedSkills,
        List<String> relatedSkills,
        List<String> domains
    ) {}

    public record Compression(Integer beforeChars, Integer afterChars, String beforeText, String afterText) {}

    public record HistoryMsg(String role, String content) {}

    /**
     * {@code templateHash} (spec 050) identifies the prompt TEMPLATE revision, not this
     * rendered text — {@code text} embeds the profile and retrieved context and is unique
     * per request, so hashing it would be useless for grouping.
     */
    public record FinalPrompt(String text, Integer chars, Integer tokens, TokenBreakdown breakdown,
                              String templateHash) {}

    /** Estimated token share per prompt segment (best-effort, chars/4). */
    public record TokenBreakdown(Integer system, Integer context, Integer history, Integer user) {}

    public record LlmMeta(
        String provider,
        String model,
        Long latencyMs,
        Integer inputTokens,
        Integer outputTokens,
        Integer totalTokens,
        /** Spec 043 — chars/4 estimate of the full input (system+context+history+user);
         *  used for cost when the provider reports an implausible inputTokens (proxy). */
        Integer estInputTokens,
        boolean inputEstimated,
        String answer
    ) {}
}
