package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.query.HydeQueryTransformer;
import com.interviewme.aichat.service.RagTrace;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.transformer.QueryTransformer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * Spec 053 L-023/L-026 — the ADVANCED_FULL query transformation: multi-query expansion (config
 * flag, or forced by the explicit strategy) then HyDE (config flag or test-mode override, and only
 * with an embedding model). Same gating and trace stages ({@code multiQuery}, {@code hyde}) as
 * main's {@code RagService.retrieveAdvanced}.
 */
final class AdvancedQueryTransformer implements QueryTransformer {

    private final AiProperties ai;
    private final QueryTransformer multiQuery;
    private final HydeQueryTransformer hyde;
    private final Supplier<String> llmLabel;

    AdvancedQueryTransformer(AiProperties ai, QueryTransformer multiQuery, HydeQueryTransformer hyde,
                             Supplier<String> llmLabel) {
        this.ai = ai;
        this.multiQuery = multiQuery;
        this.hyde = hyde;
        this.llmLabel = llmLabel;
    }

    @Override
    public Collection<Query> transform(Query query) {
        RagRun run = RagRun.current();
        RagTrace trace = run != null ? run.trace() : new RagTrace();
        boolean forceFull = run != null && run.forceFull();
        boolean hydeOverride = run != null && run.options().hydeOverride();

        List<Query> queries = new ArrayList<>();
        if (forceFull || ai.getRag().isMultiQueryEnabled()) {
            long t0 = System.nanoTime();
            queries.addAll(multiQuery.transform(query));
            trace.setMultiQueryVariants(queries.stream().map(Query::text).toList());
            trace.addStageLatency("multiQuery", msSince(t0), llmLabel.get());
        } else {
            queries.add(query);
        }
        if (hyde != null && (ai.getRag().isHydeEnabled() || hydeOverride)) {
            long t0 = System.nanoTime();
            hyde.transform(query).stream().filter(RagQueries::isHyde).forEach(queries::add);
            trace.addStageLatency("hyde", msSince(t0), llmLabel.get());
        }
        if (run != null) {
            run.transformedQueries(queries);
            run.markRetrievalStart();
        }
        return queries;
    }

    private static long msSince(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }
}
