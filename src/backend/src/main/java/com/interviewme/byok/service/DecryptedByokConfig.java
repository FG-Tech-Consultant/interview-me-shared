package com.interviewme.byok.service;

/**
 * In-memory holder for a decrypted BYOK config. Used only inside service
 * methods for the duration of one LLM call. Caller MUST NOT persist or
 * log this record. The plaintext key field is named for clarity but is
 * NEVER serialized — the record is package-private DTO shape only.
 */
public record DecryptedByokConfig(
    String provider,
    String model,
    String customBaseUrl,
    String apiKey
) {
    @Override
    public String toString() {
        return "DecryptedByokConfig{provider=" + provider + ", model=" + model
            + ", customBaseUrl=" + customBaseUrl + ", apiKey=***}";
    }
}
