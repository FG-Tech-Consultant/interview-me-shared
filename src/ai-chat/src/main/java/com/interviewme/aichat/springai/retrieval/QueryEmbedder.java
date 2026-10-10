package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.service.EmbeddingService;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;


/**
 * Spec 053 S-020 (C5/C7) — the query side of the platform {@link EmbeddingModel}, shared by
 * both store adapters.
 *
 * <p>Spring AI's {@code VectorStore.similaritySearch} embeds the query text internally. Main
 * embedded a hybrid query ONCE per retrieval and searched both tables with that vector; two
 * independent stores would embed it twice. So the pipeline embeds up front with
 * {@link #embed} (always a model call, timed as the {@code embedding} stage) and the stores
 * take that same vector through {@link #vectorFor}, which reuses the LAST vector embedded on
 * this thread when the text matches and calls the model otherwise.
 *
 * <p>That is exactly main's call count: one embedding request per retrieval, including a
 * repeated question in a later turn or a multi-query variant that repeats an earlier one (no
 * cross-call memo). {@link #clear} drops the thread's vector (the RAG pipeline calls it when a
 * retrieval ends).
 *
 * <p>Absent model (no {@code ai.openai.api-key} / {@code ai.ollama.base-url}): {@link #available()}
 * is false and the vector lanes are skipped, exactly as main skipped them without an
 * {@code EmbeddingClient}.
 */
@Component
public class QueryEmbedder {

    private record Last(String text, float[] vector) {
    }

    @Nullable
    private final EmbeddingModel embeddingModel;

    private final ThreadLocal<Last> last = new ThreadLocal<>();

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

    /** Embeds {@code prefixedText} (already carrying its Nomic prefix): always one model call. Failures propagate. */
    public float[] embed(String prefixedText) {
        if (embeddingModel == null) {
            throw new IllegalStateException("No EmbeddingModel configured");
        }
        last.remove();
        float[] v = embeddingModel.embed(prefixedText);
        last.set(new Last(prefixedText, v));
        return v;
    }

    /** The vector the last {@link #embed} on this thread produced for {@code prefixedText}, else a new {@link #embed}. */
    public float[] vectorFor(String prefixedText) {
        Last l = last.get();
        if (l != null && l.text().equals(prefixedText)) {
            return l.vector();
        }
        return embed(prefixedText);
    }

    /**
     * Makes {@code vector} (an earlier {@link #embed} result for {@code prefixedText}) the
     * thread's last vector again, so the next store search for that text reuses it instead
     * of a second model call (the HyDE lane is searched after the multi-query lanes).
     */
    public void reuse(String prefixedText, float[] vector) {
        last.set(new Last(prefixedText, vector));
    }

    /** Forgets this thread's last vector. */
    public void clear() {
        last.remove();
    }

    /** pgvector literal of {@link #embed}. */
    public String embedLiteral(String prefixedText) {
        return EmbeddingService.floatArrayToString(embed(prefixedText));
    }
}
