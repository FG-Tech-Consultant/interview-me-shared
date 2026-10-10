package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.service.RetrievedDocument;
import dev.langchain4j.data.embedding.Embedding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-026 (C12) — per-call state of one RAG retrieval, carried on the calling thread while
 * {@link LangChain4jRagPipeline} runs an augmentor.
 *
 * <p>The augmentors are built once ({@link AugmentorRegistry}); what differs per call — the
 * {@link RagTrace}, the test-mode {@link RagOptions}, the resolved re-rank provider, the lanes seen
 * for the primary query, the rendered context — lives here. The augmentors run on the caller's
 * thread (direct executor), so a thread-local is safe. The TENANT is deliberately NOT read from
 * here by any retriever or filter: it travels in the query's invocation parameters
 * ({@code TenantFilters}).
 */
public final class RagRun {

    private static final ThreadLocal<RagRun> HOLDER = new ThreadLocal<>();

    private final long tenantId;
    private final String question;
    private final RagTrace trace;
    private final RagOptions options;
    private final boolean forceFull;
    private final String rerankProvider;

    // primary-query lanes, pushed into the trace by the aggregator
    private final List<RetrievedDocument> lexical = new ArrayList<>();
    private final List<RetrievedDocument> vector = new ArrayList<>();
    /** Query embeddings memoised per retrieval query OBJECT (identity) and text — see {@link RunScopedEmbeddingModel}. */
    private final Map<Object, Map<String, Embedding>> embeddingMemo = new java.util.IdentityHashMap<>();
    private static final Object NO_QUERY = new Object();
    private dev.langchain4j.rag.query.Query currentQuery;
    private dev.langchain4j.rag.query.Query primaryQuery;
    private long embeddingMs;
    private long retrievalStartNanos;
    private boolean graphDone;
    private String graphContext = "";
    private String context;
    private List<dev.langchain4j.rag.query.Query> transformedQueries = List.of();

    private RagRun(long tenantId, String question, RagTrace trace, RagOptions options, boolean forceFull,
                   String rerankProvider) {
        this.tenantId = tenantId;
        this.question = question;
        this.trace = trace != null ? trace : new RagTrace();
        this.options = options != null ? options : RagOptions.defaults();
        this.forceFull = forceFull;
        this.rerankProvider = rerankProvider;
        this.retrievalStartNanos = System.nanoTime();
    }

    public static Scope open(long tenantId, String question, RagTrace trace, RagOptions options, boolean forceFull,
                             String rerankProvider) {
        RagRun previous = HOLDER.get();
        RagRun run = new RagRun(tenantId, question, trace, options, forceFull, rerankProvider);
        HOLDER.set(run);
        return new Scope(run, previous);
    }

    /** The run of the current thread, or {@code null} outside the pipeline. */
    public static RagRun current() {
        return HOLDER.get();
    }

    public long tenantId() { return tenantId; }
    public String question() { return question; }
    public RagTrace trace() { return trace; }
    public RagOptions options() { return options; }
    /** Explicit ADVANCED_FULL strategy: run multi-query + compression even when their flags are off. */
    public boolean forceFull() { return forceFull; }
    public String rerankProvider() { return rerankProvider; }

    List<RetrievedDocument> lexical() { return lexical; }
    List<RetrievedDocument> vector() { return vector; }
    /** The memo of the query the vector lanes are retrieving for right now. */
    Map<String, Embedding> embeddingMemo() {
        return embeddingMemo.computeIfAbsent(currentQuery != null ? currentQuery : NO_QUERY, k -> new HashMap<>());
    }

    /** Runs {@code retrieval} with {@code query} as the current retrieval query (embedding memo scope). */
    <T> T retrievingFor(dev.langchain4j.rag.query.Query query, java.util.function.Supplier<T> retrieval) {
        dev.langchain4j.rag.query.Query previous = currentQuery;
        currentQuery = query;
        try {
            return retrieval.get();
        } finally {
            currentQuery = previous;
        }
    }

    /**
     * Whether {@code query} is the user's question itself — the first retrieval query of this attempt
     * carrying the question's text (not a multi-query variant that happens to repeat it, not HyDE).
     * Main traced only the first query's lanes.
     */
    boolean isPrimary(dev.langchain4j.rag.query.Query query) {
        if (primaryQuery == null && !RagQueries.isHyde(query) && question.equals(query.text())) {
            primaryQuery = query;
        }
        return primaryQuery == query;
    }
    long embeddingMs() { return embeddingMs; }
    void addEmbeddingMs(long ms) { embeddingMs += ms; }
    long retrievalStartNanos() { return retrievalStartNanos; }
    void markRetrievalStart() { retrievalStartNanos = System.nanoTime(); }
    boolean graphDone() { return graphDone; }
    String graphContext() { return graphContext; }
    void graph(String graphContext) { this.graphDone = true; this.graphContext = graphContext; }

    /** A failed fallback step must not leak its partial lanes / context into the next one. */
    void resetAttempt() {
        lexical.clear();
        // each fallback step embeds its queries again, as each pre-053 retrieval method did
        embeddingMemo.clear();
        primaryQuery = null;
        vector.clear();
        graphDone = false;
        graphContext = "";
        context = null;
        retrievalStartNanos = System.nanoTime();
    }

    /** The query transformer's output, in order (LangChain4j hands the aggregator an unordered map). */
    List<dev.langchain4j.rag.query.Query> transformedQueries() { return transformedQueries; }
    void transformedQueries(List<dev.langchain4j.rag.query.Query> queries) { this.transformedQueries = List.copyOf(queries); }

    /** The rendered RAG context (set by {@link SystemPromptContentInjector}). */
    public String context() { return context; }
    void context(String context) { this.context = context; }

    public static final class Scope implements AutoCloseable {
        private final RagRun run;
        private final RagRun previous;

        private Scope(RagRun run, RagRun previous) {
            this.run = run;
            this.previous = previous;
        }

        public RagRun run() {
            return run;
        }

        @Override
        public void close() {
            if (previous == null) {
                HOLDER.remove();
            } else {
                HOLDER.set(previous);
            }
        }
    }
}
