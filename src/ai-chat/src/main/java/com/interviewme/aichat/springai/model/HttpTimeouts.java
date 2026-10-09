package com.interviewme.aichat.springai.model;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Spec 053 S-004 — HTTP timeouts for every platform model, the Spring AI home of main's
 * {@code LlmHttpTimeouts}. Connect fails fast (dead endpoint, failover in seconds); read
 * allows the slowest legitimate generation. Same environment variables as main:
 * {@code AI_CLIENT_CONNECT_TIMEOUT_MS} (default 5 s) and {@code AI_CLIENT_READ_TIMEOUT_MS}
 * (default 120 s).
 */
public final class HttpTimeouts {

    private HttpTimeouts() {
    }

    public static long connectTimeoutMs() {
        return parse(System.getenv("AI_CLIENT_CONNECT_TIMEOUT_MS"), 5_000L);
    }

    public static long readTimeoutMs() {
        return parse(System.getenv("AI_CLIENT_READ_TIMEOUT_MS"), 120_000L);
    }

    /** A fresh {@link RestClient.Builder} over a {@link SimpleClientHttpRequestFactory} with both timeouts set. */
    public static RestClient.Builder restClientBuilder() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs()));
        return RestClient.builder().requestFactory(factory);
    }

    static long parse(String value, long fallback) {
        try {
            return value != null && !value.isBlank() ? Long.parseLong(value.trim()) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
