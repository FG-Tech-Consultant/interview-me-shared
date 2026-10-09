package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.service.EmbeddingService;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spec 053 S-020 (C5/C7) — the query side of the platform {@link EmbeddingModel}, shared by
 * both store adapters.
 *
 * <p>Spring AI's {@code VectorStore.similaritySearch} embeds the query text internally. Main
 * embedded a hybrid query ONCE and searched both tables with that vector; two independent
 * stores would embed it twice (a second local-model round trip per turn). This holder keeps
 * the last few query vectors (keyed by the already-prefixed text), so the pipeline can embed
 * up front, time that as the {@code embedding} stage, and let both stores hit the memo.
 *
 * <p>Absent model (no {@code ai.openai.api-key} / {@code ai.ollama.base-url}): {@link #available()}
 * is false and the vector lanes are skipped, exactly as main skipped them without an
 * {@code EmbeddingClient}.
 */
@Component
public class QueryEmbedder {

    private static final int MEMO_SIZE = 32;

    @Nullable
    private final EmbeddingModel embeddingModel;

    private final Map<String, float[]> memo = new LinkedHashMap<>(MEMO_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
            return size() > MEMO_SIZE;
        }
    };

    public QueryEmbedder(@Nullable EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    public boolean available() {
        return embeddingModel != null;
    }

    @Nullable
    public EmbeddingModel model() {
        return embeddingModel;
    }

    /** The vector of {@code prefixedText} (already carrying its Nomic prefix). Failures propagate. */
    public float[] embed(String prefixedText) {
        if (embeddingModel == null) {
            throw new IllegalStateException("No EmbeddingModel configured");
        }
        synchronized (memo) {
            float[] hit = memo.get(prefixedText);
            if (hit != null) return hit;
        }
        float[] v = embeddingModel.embed(prefixedText);
        synchronized (memo) {
            memo.put(prefixedText, v);
        }
        return v;
    }

    /** pgvector literal of {@link #embed}. */
    public String embedLiteral(String prefixedText) {
        return EmbeddingService.floatArrayToString(embed(prefixedText));
    }
}
