package com.interviewme.aichat.springai.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import org.springframework.ai.embedding.EmbeddingModel;

import java.util.List;

/**
 * Spec 053 S-011 (C5) — the existing {@link EmbeddingClient} port over a Spring AI
 * {@link EmbeddingModel}. A RAW passthrough: no Nomic prefix is added, because the
 * existing callers ({@code RagService}, {@code ChunkingService}, {@code MatchingService},
 * …) prepend {@code search_query: } / {@code search_document: } themselves. Framework code
 * that embeds internally (the {@code VectorStore} adapters) uses {@link NomicPrefix}.
 */
public class EmbeddingClientPortAdapter implements EmbeddingClient {

    private final EmbeddingModel embeddingModel;

    public EmbeddingClientPortAdapter(EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    @Override
    public float[] embed(String text) {
        return embeddingModel.embed(text);
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        return embeddingModel.embed(texts);
    }

    public EmbeddingModel embeddingModel() {
        return embeddingModel;
    }
}
