package com.interviewme.aichat.lc4j.fake;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-005 (C19) — deterministic, offline {@link EmbeddingModel} for tests: the SHA-256 of
 * the text seeds a 768-d vector, normalised to unit length. Same text → same vector; different
 * texts → effectively unrelated vectors. Records the texts it was asked to embed, so wiring tests
 * can assert what reached the model (e.g. the Nomic {@code search_query: } prefix).
 */
public final class FakeEmbeddingModel implements EmbeddingModel {

    public static final int DIMENSION = 768;

    private final List<String> seen = new ArrayList<>();

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        List<Embedding> out = new ArrayList<>(textSegments.size());
        for (TextSegment segment : textSegments) {
            synchronized (seen) {
                seen.add(segment.text());
            }
            out.add(Embedding.from(vector(segment.text())));
        }
        return Response.from(out);
    }

    @Override
    public int dimension() {
        return DIMENSION;
    }

    @Override
    public String modelName() {
        return "fake-embedding-v1";
    }

    /** Texts embedded so far, in order. */
    public List<String> seenTexts() {
        synchronized (seen) {
            return List.copyOf(seen);
        }
    }

    /** The deterministic unit vector for {@code text}. */
    public static float[] vector(String text) {
        float[] v = new float[DIMENSION];
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] block = sha.digest(text.getBytes(StandardCharsets.UTF_8));
            int filled = 0;
            int counter = 0;
            while (filled < DIMENSION) {
                for (int i = 0; i < block.length && filled < DIMENSION; i++) {
                    v[filled++] = (block[i] & 0xFF) / 127.5f - 1.0f;
                }
                sha.reset();
                sha.update(block);
                sha.update((byte) counter++);
                block = sha.digest();
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        double norm = 0;
        for (float x : v) norm += x * x;
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < v.length; i++) v[i] = (float) (v[i] / norm);
        }
        return v;
    }
}
