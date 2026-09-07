package com.interviewme.salary.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.salary.dto.SalarySuggestion;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Wave 31 — Caffeine cache for {@code /api/v1/jobs/suggest-salary}.
 *
 * <p>Heap budget: 10k entries × ~500 bytes ≈ 5 MB. Stats are recorded
 * so {@code /actuator/metrics} exposes hit / miss / eviction counters.
 *
 * <p>BYOK callers BYPASS the cache (their LLM cost should always be
 * billed to their key) — the bypass happens in
 * {@code SalarySuggestionService}, not here.
 */
@Configuration
public class SalaryCacheConfig {

    @Bean
    public Cache<String, SalarySuggestion> salarySuggestionCache() {
        return Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofHours(24))
            .recordStats()
            .build();
    }
}
