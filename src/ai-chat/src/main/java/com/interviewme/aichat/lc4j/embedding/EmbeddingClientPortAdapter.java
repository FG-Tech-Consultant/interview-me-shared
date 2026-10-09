package com.interviewme.aichat.lc4j.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;

import java.util.List;
import java.util.Objects;

/**
 * Spec 053 L-011 (C5) — keeps the {@link EmbeddingClient} port alive over a LangChain4j
 * {@link EmbeddingModel}, so {@code MatchingService}, {@code RagasEvaluator}, the RAG services and
 * their tests stay unchanged.
 *
 * <p>RAW passthrough: no Nomic prefix is added here, because every existing caller of the port
 * already prepends its own {@code search_query: } / {@code search_document: }. Framework code uses
 * {@link NomicPrefixEmbeddingModel} instead.
 */
public final class EmbeddingClientPortAdapter implements EmbeddingClient {

    private final EmbeddingModel model;

    public EmbeddingClientPortAdapter(EmbeddingModel model) {
        this.model = Objects.requireNonNull(model, "model");
    }

    @Override
    public float[] embed(String text) {
        return model.embed(text).content().vector();
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        List<TextSegment> segments = texts.stream().map(TextSegment::from).toList();
        return model.embedAll(segments).content().stream().map(Embedding::vector).toList();
    }
}
