package com.interviewme.aichat.lc4j.ingestion;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-021 (C6) — chunk ingestion keeps main's leniency: a chunk whose embedding cannot be
 * computed (or every chunk, when no embedding model is configured) is still stored, with a NULL
 * embedding, so the lexical lane finds it. The batch call is tried first; on failure each segment
 * is embedded alone and the failures become {@code null}.
 */
@Slf4j
public final class LenientEmbeddingModel implements EmbeddingModel {

    private final EmbeddingModel delegate;

    /** @param delegate the prefixed model, or {@code null} for "no embeddings" */
    public LenientEmbeddingModel(EmbeddingModel delegate) {
        this.delegate = delegate;
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
        List<Embedding> out = new ArrayList<>(segments.size());
        if (delegate == null) {
            segments.forEach(s -> out.add(null));
            return Response.from(out);
        }
        try {
            return delegate.embedAll(segments);
        } catch (Exception batchFailure) {
            for (TextSegment s : segments) {
                try {
                    out.add(delegate.embedAll(List.of(s)).content().get(0));
                } catch (Exception e) {
                    log.warn("Embedding generation failed for chunk: {}", e.getMessage());
                    out.add(null);
                }
            }
            return Response.from(out);
        }
    }

    @Override
    public int dimension() {
        return delegate != null ? delegate.dimension() : 768;
    }

    @Override
    public String modelName() {
        return delegate != null ? delegate.modelName() : "none";
    }
}
