package com.interviewme.aichat.client;

import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.time.Duration;

/**
 * Spec 048 — shared HTTP timeouts for every LLM/embedding RestClient. Before
 * this, clients had NO timeouts: a dead/black-holed provider endpoint hung the
 * request thread indefinitely (observed on DEV: a dropped base-url held the
 * chat thread past Cloudflare's 100s limit and failover never triggered).
 *
 * <p>Connect fails fast (dead endpoint → failover in seconds); read allows the
 * slowest legitimate generation. Tune via AI_CLIENT_CONNECT_TIMEOUT_MS /
 * AI_CLIENT_READ_TIMEOUT_MS (system properties are read once at startup via
 * the env-populated defaults below).</p>
 */
public final class LlmHttpTimeouts {

    private LlmHttpTimeouts() {
    }

    public static SimpleClientHttpRequestFactory requestFactory() {
        long connectMs = parse(System.getenv("AI_CLIENT_CONNECT_TIMEOUT_MS"), 5_000L);
        long readMs = parse(System.getenv("AI_CLIENT_READ_TIMEOUT_MS"), 120_000L);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(connectMs));
        factory.setReadTimeout(Duration.ofMillis(readMs));
        return factory;
    }

    private static long parse(String value, long fallback) {
        try {
            return value != null && !value.isBlank() ? Long.parseLong(value.trim()) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
