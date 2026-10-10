package com.interviewme.aichat.lc4j.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;

import java.time.Duration;

/**
 * Spec 053 (owner review 1.1.0, request parity) — transport decorator for the OpenAI-compatible
 * chat models. LangChain4j's {@code OpenAiChatModel} always adds {@code "stream": false} to a
 * synchronous chat request; main's hand-written client sent exactly
 * {@code {model, messages, max_tokens, temperature}}. This decorator removes that one top-level
 * {@code "stream": false} field before the request leaves, so the body the claude-proxy (or a
 * BYOK OpenAI endpoint) receives is main's. Everything else — messages, parameters, headers,
 * streaming requests — passes through untouched.
 */
public final class OpenAiRequestShapeHttpClient implements HttpClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient delegate;

    OpenAiRequestShapeHttpClient(HttpClient delegate) {
        this.delegate = delegate;
    }

    /** Wraps {@code builder}: every client it builds strips {@code "stream": false}. */
    public static HttpClientBuilder wrap(HttpClientBuilder builder) {
        return new HttpClientBuilder() {
            @Override
            public Duration connectTimeout() {
                return builder.connectTimeout();
            }

            @Override
            public HttpClientBuilder connectTimeout(Duration timeout) {
                builder.connectTimeout(timeout);
                return this;
            }

            @Override
            public Duration readTimeout() {
                return builder.readTimeout();
            }

            @Override
            public HttpClientBuilder readTimeout(Duration timeout) {
                builder.readTimeout(timeout);
                return this;
            }

            @Override
            public HttpClient build() {
                return new OpenAiRequestShapeHttpClient(builder.build());
            }
        };
    }

    @Override
    public SuccessfulHttpResponse execute(HttpRequest request) {
        return delegate.execute(withoutStreamFalse(request));
    }

    @Override
    public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
        delegate.execute(request, parser, listener);
    }

    static HttpRequest withoutStreamFalse(HttpRequest request) {
        String body = request.body();
        if (body == null || !body.contains("\"stream\"")) {
            return request;
        }
        try {
            if (!(MAPPER.readTree(body) instanceof ObjectNode root)
                    || !root.has("stream") || !root.get("stream").isBoolean() || root.get("stream").booleanValue()) {
                return request;
            }
            root.remove("stream");
            return HttpRequest.builder()
                    .method(request.method())
                    .url(request.url())
                    .headers(request.headers())
                    .body(MAPPER.writeValueAsString(root))
                    .build();
        } catch (JsonProcessingException e) {
            return request;
        }
    }
}
