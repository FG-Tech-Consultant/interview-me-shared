package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.service.RetrievedDocument;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.function.Supplier;

/**
 * Spec 053 L-026 (C12) — decorator that records a retriever's work into the call's {@link RagTrace}
 * (LangChain4j's retriever listeners carry no per-call state we could hang the trace on).
 *
 * <ul>
 *   <li>{@link Kind#LEXICAL} — "lexical" stage time and the lexical lane, for the primary query;</li>
 *   <li>{@link Kind#VECTOR} — "embedding" and "vector" stage times (embedding measured apart) and
 *       the vector lane, for the primary query; a failed query embedding yields no results;</li>
 *   <li>{@link Kind#SIMPLE} — the SIMPLE strategy's single vector lane, with main's exact trace and
 *       failure semantics (warnings {@code embeddingFailed} / {@code vectorFailed}, never throws);</li>
 *   <li>{@link Kind#HYDE} / {@link Kind#ROUTED} — no trace; a failed embedding yields no results.</li>
 * </ul>
 * The "primary query" is the user's question itself (not a multi-query variant, not a HyDE passage),
 * matching main, which traced only the first query's lanes.
 */
@Slf4j
public final class TracingContentRetriever implements ContentRetriever {

    public enum Kind { LEXICAL, VECTOR, SIMPLE, HYDE, ROUTED }

    private final ContentRetriever delegate;
    private final Kind kind;
    private final String name;
    private final Supplier<String> embeddingLabel;

    private TracingContentRetriever(ContentRetriever delegate, Kind kind, String name, Supplier<String> embeddingLabel) {
        this.delegate = delegate;
        this.kind = kind;
        this.name = name;
        this.embeddingLabel = embeddingLabel;
    }

    public static TracingContentRetriever lexical(ContentRetriever delegate, String name) {
        return new TracingContentRetriever(delegate, Kind.LEXICAL, name, null);
    }

    public static TracingContentRetriever vector(ContentRetriever delegate, String name) {
        return new TracingContentRetriever(delegate, Kind.VECTOR, name, null);
    }

    public static TracingContentRetriever simple(ContentRetriever delegate, Supplier<String> embeddingLabel) {
        return new TracingContentRetriever(delegate, Kind.SIMPLE, "simple", embeddingLabel);
    }

    public static TracingContentRetriever hyde(ContentRetriever delegate) {
        return new TracingContentRetriever(delegate, Kind.HYDE, "hyde", null);
    }

    public static TracingContentRetriever routed(ContentRetriever delegate, String name) {
        return new TracingContentRetriever(delegate, Kind.ROUTED, name, null);
    }

    public Kind kind() {
        return kind;
    }

    @Override
    public List<Content> retrieve(Query query) {
        RagRun run = RagRun.current();
        if (run == null) {
            return retrieve(query, null, false);
        }
        boolean primary = run.isPrimary(query);
        // Main embedded each retrieval query once per hybrid call (both vector lanes share it) and
        // again for every further query, even one with the same text: the memo is per query object.
        return run.retrievingFor(query, () -> retrieve(query, run, primary));
    }

    private List<Content> retrieve(Query query, RagRun run, boolean primary) {
        return switch (kind) {
            case LEXICAL -> lexical(query, run, primary);
            case VECTOR -> vector(query, run, primary);
            case SIMPLE -> simple(query, run);
            case HYDE, ROUTED -> {
                try {
                    yield delegate.retrieve(query);
                } catch (QueryEmbeddingFailedException e) {
                    yield List.of();
                }
            }
        };
    }

    private List<Content> lexical(Query query, RagRun run, boolean primary) {
        long t0 = System.nanoTime();
        List<Content> out = delegate.retrieve(query);
        if (primary) {
            run.trace().accumulateStage("lexical", msSince(t0));
            out.forEach(c -> run.lexical().add(RagSegments.toRetrievedDocument(c)));
        }
        return out;
    }

    private List<Content> vector(Query query, RagRun run, boolean primary) {
        long emb0 = run != null ? run.embeddingMs() : 0;
        long t0 = System.nanoTime();
        List<Content> out;
        try {
            out = delegate.retrieve(query);
        } catch (QueryEmbeddingFailedException e) {
            out = List.of();
        }
        if (primary) {
            long embMs = run.embeddingMs() - emb0;
            run.trace().accumulateStage("embedding", embMs);
            run.trace().accumulateStage("vector", Math.max(0, msSince(t0) - embMs));
            out.forEach(c -> run.vector().add(RagSegments.toRetrievedDocument(c)));
        }
        return out;
    }

    private List<Content> simple(Query query, RagRun run) {
        RagTrace trace = run != null ? run.trace() : new RagTrace();
        long emb0 = run != null ? run.embeddingMs() : 0;
        long t0 = System.nanoTime();
        List<Content> out;
        try {
            out = delegate.retrieve(query);
        } catch (QueryEmbeddingFailedException e) {
            trace.addWarning("embeddingFailed");
            out = List.of();
        } catch (Exception e) {
            log.warn("Vector search failed for RAG: {}", e.getMessage());
            trace.addWarning("vectorFailed");
            out = List.of();
        }
        long embMs = run != null ? run.embeddingMs() - emb0 : 0;
        trace.addStageLatency("embedding", embMs, embeddingLabel != null ? embeddingLabel.get() : null);
        trace.addStageLatency("vector", Math.max(0, msSince(t0) - embMs));
        List<RetrievedDocument> docs = out.stream().map(RagSegments::toRetrievedDocument).toList();
        trace.setVectorResults(docs);
        trace.setPreRerank(docs);
        trace.addFunnel("vectorHits", docs.size());
        log.info("RAG retrieval resultsFound={} types=[{}]", docs.size(),
                docs.stream().map(RetrievedDocument::getContentType).reduce((a, b) -> a + "," + b).orElse("none"));
        return out;
    }

    private static long msSince(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    @Override
    public String toString() {
        return "Tracing[" + kind + ":" + name + "]";
    }
}
