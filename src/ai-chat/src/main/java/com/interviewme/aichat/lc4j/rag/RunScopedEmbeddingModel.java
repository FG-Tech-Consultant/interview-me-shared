package com.interviewme.aichat.lc4j.rag;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Spec 053 L-022 — query-side embedding decorator for the vector retrievers. Inside a
 * {@link RagRun} it:
 * <ul>
 *   <li>embeds each query text once per call (main embedded the question once for both vector
 *       lanes; two stock retrievers would embed it twice), failures included;</li>
 *   <li>times the embedding separately (main's "embedding" stage, apart from "vector");</li>
 *   <li>turns a failure into {@link QueryEmbeddingFailedException}, which the vector lanes treat as
 *       "no vector results".</li>
 * </ul>
 * Outside a run it is a plain passthrough.
 */
@Slf4j
public final class RunScopedEmbeddingModel implements EmbeddingModel {

    private static final Embedding FAILED = Embedding.from(new float[]{Float.NaN});

    private final EmbeddingModel delegate;
    private final String memoKey;

    /** @param delegate the prefixed model; @param memoKey distinguishes query from document embeddings */
    public RunScopedEmbeddingModel(EmbeddingModel delegate, String memoKey) {
        this.delegate = delegate;
        this.memoKey = memoKey;
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
        RagRun run = RagRun.current();
        if (run == null || segments.size() != 1) {
            return delegate.embedAll(segments);
        }
        String key = memoKey + "|" + segments.get(0).text();
        Embedding cached = run.embeddingMemo().get(key);
        if (cached == FAILED) {
            throw new QueryEmbeddingFailedException(new IllegalStateException("embedding already failed in this call"));
        }
        if (cached != null) {
            return Response.from(List.of(cached));
        }
        long t0 = System.nanoTime();
        try {
            Response<List<Embedding>> response = delegate.embedAll(segments);
            run.embeddingMemo().put(key, response.content().get(0));
            return response;
        } catch (Exception e) {
            log.warn("Query embedding generation failed: {}", e.getMessage());
            run.embeddingMemo().put(key, FAILED);
            throw new QueryEmbeddingFailedException(e);
        } finally {
            run.addEmbeddingMs((System.nanoTime() - t0) / 1_000_000);
        }
    }

    @Override
    public int dimension() {
        return delegate.dimension();
    }

    @Override
    public String modelName() {
        return delegate.modelName();
    }
}
