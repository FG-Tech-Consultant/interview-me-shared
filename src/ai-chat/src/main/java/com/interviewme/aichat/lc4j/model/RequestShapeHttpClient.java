package com.interviewme.aichat.lc4j.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 (owner review 1.1.0, request parity) — transport decorator that puts the stock
 * LangChain4j provider models' synchronous chat requests into the exact shape main's hand-written
 * {@code RestClient} clients sent. The models build the request (messages, parameters, auth); this
 * only removes what LangChain4j adds and main never sent, field by field:
 *
 * <ul>
 *   <li><b>OpenAI-compatible</b> ({@code /chat/completions}): drops {@code "stream": false} →
 *       {@code {model, messages, max_tokens, temperature}};</li>
 *   <li><b>Anthropic</b> ({@code /messages}): drops {@code "stream": false}; a single-text-block
 *       {@code content} / {@code system} array becomes the plain string main sent;</li>
 *   <li><b>Gemini</b> ({@code :generateContent}): drops {@code systemInstruction.role} and the
 *       default {@code responseMimeType: "text/plain"} / {@code candidateCount: 1}; the API key moves
 *       from the {@code x-goog-api-key} header back to main's {@code ?key=} query parameter;</li>
 *   <li><b>Ollama</b> ({@code /api/chat}): drops empty {@code tool_calls}, {@code tools} and
 *       {@code options.stop} arrays → {@code {model, messages, stream, options{num_predict,
 *       temperature, num_ctx}}}.</li>
 * </ul>
 * Streaming requests and anything that is not a JSON object pass through untouched.
 */
public final class RequestShapeHttpClient implements HttpClient {

    public enum Flavor { OPENAI, ANTHROPIC, GEMINI, OLLAMA }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient delegate;
    private final Flavor flavor;

    RequestShapeHttpClient(HttpClient delegate, Flavor flavor) {
        this.delegate = delegate;
        this.flavor = flavor;
    }

    /** Wraps {@code builder}: every client it builds reshapes requests for {@code flavor}. */
    public static HttpClientBuilder wrap(HttpClientBuilder builder, Flavor flavor) {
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
                return new RequestShapeHttpClient(builder.build(), flavor);
            }
        };
    }

    @Override
    public SuccessfulHttpResponse execute(HttpRequest request) {
        return delegate.execute(reshape(request, flavor));
    }

    @Override
    public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
        delegate.execute(request, parser, listener);
    }

    static HttpRequest reshape(HttpRequest request, Flavor flavor) {
        String body = request.body();
        if (body == null || body.isBlank()) {
            return request;
        }
        try {
            if (!(MAPPER.readTree(body) instanceof ObjectNode root)) {
                return request;
            }
            String url = request.url();
            Map<String, List<String>> headers = request.headers();
            switch (flavor) {
                case OPENAI -> removeFalse(root, "stream");
                case ANTHROPIC -> {
                    removeFalse(root, "stream");
                    if (root.get("system") instanceof ArrayNode system && singleText(system) != null) {
                        root.put("system", singleText(system));
                    }
                    if (root.get("messages") instanceof ArrayNode messages) {
                        for (JsonNode m : messages) {
                            if (m instanceof ObjectNode msg && msg.get("content") instanceof ArrayNode content
                                    && singleText(content) != null) {
                                msg.put("content", singleText(content));
                            }
                        }
                    }
                }
                case GEMINI -> {
                    if (root.get("systemInstruction") instanceof ObjectNode si) {
                        si.remove("role");
                    }
                    if (root.get("generationConfig") instanceof ObjectNode gc) {
                        if ("text/plain".equals(gc.path("responseMimeType").asText(null))) gc.remove("responseMimeType");
                        if (gc.path("candidateCount").isInt() && gc.get("candidateCount").intValue() == 1) gc.remove("candidateCount");
                    }
                    String key = header(headers, "x-goog-api-key");
                    if (key != null) {
                        headers = withoutHeader(headers, "x-goog-api-key");
                        url = url + (url.contains("?") ? "&" : "?") + "key=" + URLEncoder.encode(key, StandardCharsets.UTF_8);
                    }
                }
                case OLLAMA -> {
                    removeEmptyArray(root, "tools");
                    if (root.get("messages") instanceof ArrayNode messages) {
                        for (JsonNode m : messages) {
                            if (m instanceof ObjectNode msg) removeEmptyArray(msg, "tool_calls");
                        }
                    }
                    if (root.get("options") instanceof ObjectNode options) {
                        removeEmptyArray(options, "stop");
                    }
                }
            }
            return HttpRequest.builder()
                    .method(request.method())
                    .url(url)
                    .headers(headers)
                    .body(MAPPER.writeValueAsString(root))
                    .build();
        } catch (JsonProcessingException e) {
            return request;
        }
    }

    private static void removeFalse(ObjectNode node, String field) {
        if (node.get(field) != null && node.get(field).isBoolean() && !node.get(field).booleanValue()) {
            node.remove(field);
        }
    }

    private static void removeEmptyArray(ObjectNode node, String field) {
        if (node.get(field) instanceof ArrayNode a && a.isEmpty()) {
            node.remove(field);
        }
    }

    /** The text of a one-element {@code [{"type":"text","text":...}]} array, else {@code null}. */
    private static String singleText(ArrayNode blocks) {
        if (blocks.size() != 1 || !(blocks.get(0) instanceof ObjectNode b) || b.size() != 2
                || !"text".equals(b.path("type").asText()) || !b.path("text").isTextual()) {
            return null;
        }
        return b.get("text").asText();
    }

    private static String header(Map<String, List<String>> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && e.getValue() != null && !e.getValue().isEmpty()) {
                return e.getValue().get(0);
            }
        }
        return null;
    }

    private static Map<String, List<String>> withoutHeader(Map<String, List<String>> headers, String name) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        headers.forEach((k, v) -> {
            if (k == null || !k.equalsIgnoreCase(name)) out.put(k, new ArrayList<>(v));
        });
        return out;
    }
}
