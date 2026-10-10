package com.interviewme.aichat.byok;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Spec 053 C-006 — framework-neutral description of a user's BYOK model for ONE call.
 * Replaces passing a hand-built {@code LlmClient} into the router, so the router's public
 * API mentions no client SPI (which the framework branches delete).
 *
 * <p>The decrypted key is a {@code char[]} the caller may wipe after the call; it is never
 * logged: {@link #toString()} redacts it. {@code configHash} identifies the
 * (provider, baseUrl, model, key) tuple without revealing the key — the framework
 * branches use it as a model-cache key.
 *
 * @param provider   {@code openai} | {@code claude} | {@code gemini} | {@code custom-openai}
 * @param baseUrl    custom base URL ({@code custom-openai} only), otherwise null
 * @param model      model id
 * @param apiKey     plaintext key, for the duration of the call only
 * @param configHash stable hash of the tuple (see {@link #of})
 */
public record ByokModelSpec(
        String provider,
        String baseUrl,
        String model,
        char[] apiKey,
        String configHash
) {

    /** Builds a spec and derives {@code configHash} (SHA-256, 16 hex chars). */
    public static ByokModelSpec of(String provider, String baseUrl, String model, String apiKey) {
        char[] key = apiKey == null ? null : apiKey.toCharArray();
        return new ByokModelSpec(provider, baseUrl, model, key, hash(provider, baseUrl, model, apiKey));
    }

    /** The key as a String, for client builders that need one ({@code null} stays {@code null}, as before). */
    public String apiKeyAsString() {
        return apiKey == null ? null : new String(apiKey);
    }

    private static String hash(String provider, String baseUrl, String model, String apiKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String material = provider + "\n" + baseUrl + "\n" + model + "\n" + apiKey;
            byte[] out = digest.digest(material.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(out).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Override
    public String toString() {
        return "ByokModelSpec{provider=" + provider + ", baseUrl=" + baseUrl + ", model=" + model
                + ", apiKey=***, configHash=" + configHash + "}";
    }
}
