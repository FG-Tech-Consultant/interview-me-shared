package com.interviewme.aichat.lc4j.model;

import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.jdk.JdkHttpClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Spec 053 L-004 — HTTP timeouts for every LangChain4j provider model (chat, embedding, BYOK).
 *
 * <p>Same knobs and defaults as main's {@code LlmHttpTimeouts}: connect fails fast (dead
 * endpoint → failover in seconds), read allows the slowest legitimate generation. Tuned by the
 * env vars {@code AI_CLIENT_CONNECT_TIMEOUT_MS} (default 5 s) / {@code AI_CLIENT_READ_TIMEOUT_MS}
 * (default 120 s) — there is no {@code ai.*} key for them, on any branch.
 *
 * <p>Why a custom {@link HttpClientBuilder} instead of the builders' {@code .timeout(..)}: in
 * LangChain4j 1.22 a model's {@code timeout} is applied as BOTH the connect and the read timeout
 * (it overrides whatever the HTTP client builder carries), so a separate connect timeout is only
 * possible on the transport. HTTP/1.1 is pinned to match main's {@code SimpleClientHttpRequestFactory}
 * (the JDK default would attempt an h2c upgrade against the plain-http claude-proxy).
 */
public final class Lc4jHttpTimeouts {

    private Lc4jHttpTimeouts() {
    }

    public static Duration connectTimeout() {
        return Duration.ofMillis(parse(System.getenv("AI_CLIENT_CONNECT_TIMEOUT_MS"), 5_000L));
    }

    public static Duration readTimeout() {
        return Duration.ofMillis(parse(System.getenv("AI_CLIENT_READ_TIMEOUT_MS"), 120_000L));
    }

    /** A fresh transport builder per model (LangChain4j builders mutate it). */
    public static HttpClientBuilder httpClientBuilder() {
        return JdkHttpClient.builder()
                .httpClientBuilder(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1))
                .connectTimeout(connectTimeout())
                .readTimeout(readTimeout());
    }

    /**
     * BYOK transport: main's BYOK clients were plain {@code RestClient}s with NO timeouts (only the
     * platform clients had {@code LlmHttpTimeouts}). LangChain4j falls back to 15 s / 60 s when a
     * transport has none, so "no timeout" is expressed as the largest practical one.
     */
    public static HttpClientBuilder unboundedHttpClientBuilder() {
        Duration unbounded = Duration.ofMillis(Integer.MAX_VALUE);
        return JdkHttpClient.builder()
                .httpClientBuilder(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1))
                .connectTimeout(unbounded)
                .readTimeout(unbounded);
    }

    static long parse(String value, long fallback) {
        try {
            return value != null && !value.isBlank() ? Long.parseLong(value.trim()) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
