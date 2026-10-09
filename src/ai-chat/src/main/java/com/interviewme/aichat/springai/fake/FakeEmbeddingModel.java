package com.interviewme.aichat.springai.fake;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 S-005 (C19) — deterministic embedding model for tests: no network, same vector
 * for the same text on every JVM. Both impl branches implement the SAME algorithm:
 *
 * <ol>
 *   <li>{@code seed = SHA-256(UTF-8(text))} (null text = empty string);</li>
 *   <li>for block {@code k = 0, 1, 2, …}: {@code SHA-256(seed ‖ int32-big-endian(k))}, 32 bytes each,
 *       concatenated until {@value #DIMENSION} bytes exist;</li>
 *   <li>component {@code i} = {@code (unsigned byte i) / 127.5 − 1} (range [-1, 1]);</li>
 *   <li>L2-normalise to a unit vector.</li>
 * </ol>
 *
 * <p>It carries no semantics (unrelated texts are near-orthogonal); tests that need
 * similarity use the contract corpus embedding instead.
 */
public final class FakeEmbeddingModel implements EmbeddingModel {

    public static final int DIMENSION = 768;

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> out = new ArrayList<>();
        List<String> inputs = request.getInstructions();
        for (int i = 0; i < inputs.size(); i++) {
            out.add(new Embedding(vector(inputs.get(i)), i));
        }
        return new EmbeddingResponse(out);
    }

    @Override
    public float[] embed(Document document) {
        return vector(document.getText());
    }

    @Override
    public int dimensions() {
        return DIMENSION;
    }

    /** The deterministic unit vector for {@code text}. */
    public static float[] vector(String text) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] seed = sha.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            byte[] bytes = new byte[DIMENSION];
            int filled = 0;
            for (int k = 0; filled < DIMENSION; k++) {
                sha.reset();
                sha.update(seed);
                sha.update(ByteBuffer.allocate(4).putInt(k).array());
                byte[] block = sha.digest();
                int n = Math.min(block.length, DIMENSION - filled);
                System.arraycopy(block, 0, bytes, filled, n);
                filled += n;
            }
            float[] v = new float[DIMENSION];
            double norm = 0;
            for (int i = 0; i < DIMENSION; i++) {
                v[i] = (float) ((bytes[i] & 0xFF) / 127.5 - 1.0);
                norm += v[i] * v[i];
            }
            norm = Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < DIMENSION; i++) v[i] = (float) (v[i] / norm);
            }
            return v;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
