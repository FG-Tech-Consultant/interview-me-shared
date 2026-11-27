package com.interviewme.aichat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@ConfigurationProperties(prefix = "ai")
@Data
public class AiProperties {

    private String defaultProvider = "openai";
    private OpenAiConfig openai = new OpenAiConfig();
    private GeminiConfig gemini = new GeminiConfig();
    private ClaudeConfig claude = new ClaudeConfig();
    private OllamaConfig ollama = new OllamaConfig();
    private ChatConfig chat = new ChatConfig();
    private EmbeddingConfig embedding = new EmbeddingConfig();
    private AuditConfig audit = new AuditConfig();
    private RagConfig rag = new RagConfig();
    private RoutingConfig routing = new RoutingConfig();
    private EvalConfig eval = new EvalConfig();

    /**
     * Spec 048 — extra OpenAI-compatible providers registered from config alone
     * (no code change per provider). Keyed by provider name (becomes the routing
     * key, e.g. "codex"). A provider with a blank base-url is skipped.
     */
    private Map<String, ExtraProviderConfig> extraProviders = new LinkedHashMap<>();

    /**
     * Spec 048 — provider routing: optional load balancing across providers and
     * single-pass cross-provider failover. Defaults keep pre-048 behavior
     * (single default provider, no failover).
     */
    @Data
    public static class RoutingConfig {
        /** Master switch. Off → requests go to {@code defaultProvider} only. */
        private boolean enabled = false;
        /** Ordered provider candidates (first = main). Unknown names are skipped at runtime. */
        private List<String> providers = new ArrayList<>();
        /** When true, the FIRST provider is picked by weighted round-robin instead of always providers[0]. */
        private boolean loadBalancingEnabled = false;
        /** Weights aligned with {@code providers} (e.g. 70,30). Missing/short list → equal weights. */
        private List<Integer> weights = new ArrayList<>();
        /** When true, on provider failure the next untried candidate is attempted (each at most once). */
        private boolean failoverEnabled = true;
    }

    @Data
    public static class ExtraProviderConfig {
        /** OpenAI-compatible /chat/completions endpoint base URL, e.g. http://host.docker.internal:3458/v1 */
        private String baseUrl;
        /** Bearer token. Local CLI-proxy endpoints usually ignore it; required non-blank for direct APIs. */
        private String apiKey = "not-needed";
        private String chatModel;
    }

    /**
     * Spec 046 — RAG pipeline tuning. HyDE (hypothetical document embedding) is a
     * full extra LLM generation per message (6–18 s in prod) with marginal
     * retrieval benefit, so it is OFF by default; test mode can force it on to
     * demonstrate/compare.
     */
    @Data
    public static class RagConfig {
        private boolean hydeEnabled = false;
        /**
         * v1.86.0 — multi-query expansion is a full LLM call before retrieval;
         * OFF by default so the visitor path pays a single LLM generation per
         * message. The explicit ADVANCED_FULL test-mode strategy still runs it.
         */
        private boolean multiQueryEnabled = false;
        /**
         * v1.86.0 — contextual compression is a second LLM call between
         * retrieval and the answer; OFF by default (same rationale as above).
         */
        private boolean compressionEnabled = false;
        /**
         * Spec 047 — provider for the LLM-as-reranker. Rerank is a cheap 0–10
         * relevance scoring task, so it runs on a fast/local model (default ollama)
         * instead of the answer model (claude-proxy). Test mode can force it back
         * to the default provider to compare quality. Falls back to the default
         * provider if this one has no client wired.
         */
        private String rerankProvider = "ollama";
        /**
         * v1.88.2 — master switch for the re-rank stage on the DEFAULT visitor
         * path. Local rerank measured 101s on the 3-vCPU PROD host and proxy
         * rerank adds a full extra LLM call per message, so the default flow
         * skips rerank (pure RRF-fused order, truncated to topK). Explicit
         * test-mode strategies (HYBRID_RERANK / HYBRID_GRAPH_RERANK) still
         * rerank regardless, for side-by-side comparison.
         */
        private boolean rerankEnabled = true;
    }

    /**
     * Spec 043 — per-model list-price table for cost ESTIMATION (planning /
     * cross-strategy comparison). Keyed by lower-cased model name. The app runs
     * through a Max-subscription proxy whose real marginal cost is ~0; these are
     * public list prices so we can reason about "what would this cost at scale".
     * Configure under {@code ai.pricing.<model>.input-per-million} etc.
     */
    private Map<String, ModelPrice> pricing = new LinkedHashMap<>();

    @Data
    public static class ModelPrice {
        /** USD per 1,000,000 input (prompt) tokens. */
        private double inputPerMillion;
        /** USD per 1,000,000 output (completion) tokens. */
        private double outputPerMillion;
        /** Optional model context window (tokens) for utilization %. */
        private Integer contextWindow;
    }

    @Data
    public static class OpenAiConfig {
        private String apiKey;
        private String chatModel = "gpt-4o-mini";
        private String embeddingModel = "text-embedding-3-small";
        private String baseUrl = "https://api.openai.com/v1";
    }

    @Data
    public static class GeminiConfig {
        private String apiKey;
        private String chatModel = "gemini-2.0-flash";
        private String baseUrl = "https://generativelanguage.googleapis.com/v1beta";
    }

    @Data
    public static class ClaudeConfig {
        private String apiKey;
        private String chatModel = "claude-sonnet-4-6";
        private String baseUrl = "https://api.anthropic.com/v1";
    }

    @Data
    public static class OllamaConfig {
        private String baseUrl;
        private String chatModel = "qwen2.5:3b";
        private String embeddingModel = "nomic-embed-text";
    }

    @Data
    public static class ChatConfig {
        private int maxTokens = 800;
        private double temperature = 0.3;
        private int maxContextMessages = 10;
        private int rateLimitPerMinute = 5;
        private int sessionExpiryHours = 24;
        /**
         * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — total LLM tokens
         * a single public chat session may consume in {@link #sessionTokenWindowHours}
         * before further messages 429 with {@code chat_token_cap_exceeded}.
         * Per-session override lives on {@code chat_session.tokens_cap}.
         */
        private int sessionTokenCap = 10000;

        /**
         * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — rolling-window
         * length for the session token cap. When the elapsed time since
         * {@code chat_session.tokens_window_start} crosses this
         * threshold, the cap resets and a fresh window starts.
         */
        private int sessionTokenWindowHours = 24;
    }

    /** Spec 043 — RAG audit console controls. */
    @Data
    public static class AuditConfig {
        /** Master switch for always-on RAG audit persistence. */
        private boolean enabled = true;
        /** Run RAGAS quality scoring (extra async LLM call per message) and store the scores. */
        private boolean ragasEnabled = true;

        /**
         * Spec 050 — days a {@code rag_audit} row is kept before the nightly purge
         * removes it. These rows embed the visitor's question, the retrieved
         * candidate context and the answer, so an unbounded table is a standing
         * LGPD exposure. 0 or negative disables the purge (not recommended).
         */
        private int retentionDays = 90;

        /** Rows deleted per purge batch, so a large backlog drains without a long lock. */
        private int purgeBatchSize = 5_000;
    }

    /**
     * Spec 050 — RAGAS evaluation controls. Separated from {@link AuditConfig} because
     * the judge is its own subsystem with its own cost profile: real metrics cost 2–3
     * LLM calls per evaluated message where the pre-050 vibe-check cost one.
     */
    @Data
    public static class EvalConfig {

        /**
         * Provider used for grading. Blank = whatever the router picks, which means the
         * generator grades its own output — LLM judges systematically prefer their own
         * generations, so a same-model judge inflates faithfulness. Point this at a
         * different provider to get an independent signal.
         */
        private String judgeProvider;

        /** Model used for grading. Blank = provider default. */
        private String judgeModel;

        /**
         * Spec 058 — grade each answer with the other model family than the one that wrote
         * it (openai/claude-proxy answers judged by codex, codex answers by openai). Wins over
         * {@link #judgeProvider} for answers from those two providers.
         */
        private boolean crossFamily = false;

        /**
         * Fraction of answered messages scored online, 0.0–1.0. Real metrics are
         * multi-call, so grading every message roughly triples chat LLM spend; sample
         * instead. Offline golden-dataset runs ignore this and score every case.
         */
        private double samplingRate = 1.0;

        /** Max atomic claims extracted from one answer — caps a pathological decomposition. */
        private int maxClaims = 12;

        /** Reverse questions generated for answer relevancy. Ragas' reference value is 3. */
        private int relevancyQuestions = 3;

        /** Chars of retrieved context handed to the judge. */
        private int contextCharLimit = 6_000;

        /** Chars of the answer handed to the judge. */
        private int answerCharLimit = 3_000;
    }

    @Data
    public static class EmbeddingConfig {
        private String provider;
        private int dimension = 768;
        private double similarityThreshold = 0.25;
        private int topK = 10;
    }
}
