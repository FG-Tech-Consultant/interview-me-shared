package com.interviewme.salary.dto;

import java.time.Instant;

/**
 * Wave 31 — response shape for {@code POST /api/v1/jobs/suggest-salary}.
 *
 * <p>{@code source} discriminates between LLM-derived suggestions and
 * fallback responses (bound failure, BYOK error, parse failure).
 * {@code INTERNAL_BENCHMARK} is reserved for the v2 internal benchmark
 * (Wave 32+).
 */
public record SalarySuggestion(
    String currency,
    Integer min,
    Integer max,
    Source source,
    String reasoning,
    Instant generatedAt,
    boolean fromCache
) {
    public enum Source { LLM, FALLBACK, INTERNAL_BENCHMARK }

    public static SalarySuggestion fallback(String reason) {
        return new SalarySuggestion(null, null, null, Source.FALLBACK, reason, Instant.now(), false);
    }

    public SalarySuggestion withFromCache(boolean fromCache) {
        return new SalarySuggestion(currency, min, max, source, reasoning, generatedAt, fromCache);
    }
}
