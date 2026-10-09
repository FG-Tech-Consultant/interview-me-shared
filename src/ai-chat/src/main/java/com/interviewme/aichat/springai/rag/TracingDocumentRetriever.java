package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;
import org.springframework.ai.rag.preretrieval.query.expansion.QueryExpander;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.lang.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Spec 053 S-026 (C12) — stage tracing for the components when they run inside a
 * {@code RetrievalAugmentationAdvisor}. Each wrapper times its delegate and records the stage
 * ({@code vector}, {@code multiQuery}, {@code hyde}, {@code rerank}, {@code graph},
 * {@code compression}, …) on the turn's {@link RagTrace} from the query context, which also
 * streams it as a {@code StageEvent} in test mode. Without a trace in the context they are
 * pass-throughs. ({@code lexical} / {@code embedding} / {@code vector} of the hybrid lanes are
 * recorded by {@code HybridDocumentRetriever} itself.)
 *
 * <p>{@code SpringAiRagPipeline} records the same stage names explicitly, because it also has
 * to reproduce main's funnel counters and pre/post re-rank lists.
 */
public class TracingDocumentRetriever implements DocumentRetriever {

    private final String stage;
    private final DocumentRetriever delegate;
    @Nullable
    private final Supplier<String> label;

    public TracingDocumentRetriever(String stage, DocumentRetriever delegate, @Nullable Supplier<String> label) {
        this.stage = stage;
        this.delegate = delegate;
        this.label = label;
    }

    @Override
    public List<Document> retrieve(Query query) {
        long start = System.nanoTime();
        List<Document> docs = delegate.retrieve(query);
        RagTrace trace = RagQueryContext.trace(query);
        if (trace != null) {
            trace.addStageLatency(stage, msSince(start), label == null ? null : label.get());
            if ("vector".equals(stage)) {
                trace.setVectorResults(RagDocuments.toLaneHits(docs));
                trace.addFunnel("vectorHits", docs.size());
            }
        }
        return docs;
    }

    /** A traced {@link DocumentPostProcessor}. */
    public static DocumentPostProcessor postProcessor(String stage, DocumentPostProcessor delegate,
                                                      @Nullable Supplier<String> label) {
        return (query, documents) -> {
            long start = System.nanoTime();
            List<Document> out = delegate.process(query, documents);
            RagTrace trace = RagQueryContext.trace(query);
            if (trace != null) {
                if ("rerank".equals(stage)) {
                    trace.setPreRerank(RagDocuments.toRetrieved(documents));
                    trace.setPostRerank(RagDocuments.toRetrieved(out));
                }
                trace.addStageLatency(stage, msSince(start), label == null ? null : label.get());
            }
            return out;
        };
    }

    /** A traced {@link QueryExpander} (records the variants as {@code multiQuery}). */
    public static QueryExpander queryExpander(QueryExpander delegate, @Nullable Supplier<String> label) {
        return query -> {
            long start = System.nanoTime();
            List<Query> out = delegate.expand(query);
            RagTrace trace = RagQueryContext.trace(query);
            if (trace != null) {
                trace.setMultiQueryVariants(out.stream().map(Query::text).toList());
                trace.addStageLatency("multiQuery", msSince(start), label == null ? null : label.get());
            }
            return out;
        };
    }

    /** A traced {@link QueryTransformer}. */
    public static QueryTransformer queryTransformer(String stage, QueryTransformer delegate,
                                                    @Nullable Supplier<String> label) {
        return query -> {
            long start = System.nanoTime();
            Query out = delegate.transform(query);
            RagTrace trace = RagQueryContext.trace(query);
            if (trace != null) {
                trace.addStageLatency(stage, msSince(start), label == null ? null : label.get());
            }
            return out;
        };
    }

    static long msSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
