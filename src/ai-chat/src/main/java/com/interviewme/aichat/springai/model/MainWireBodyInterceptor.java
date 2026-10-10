package com.interviewme.aichat.springai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * Spec 053 C-021 — puts the chat-completion request body Spring AI serialises back into the
 * exact shape {@code c40dbcf}'s hand-written clients sent, so the wire request is main's
 * (spec 053 1.1.0 parity rule: bypass a framework default rather than accept a difference).
 *
 * <p>Only the encoding differs; text, roles, order, model, {@code max_tokens} and
 * {@code temperature} are already main's. Per dialect:
 * <ul>
 *   <li>OpenAI-compatible ({@code /chat/completions}, the claude-proxy path): drop
 *       {@code "stream": false} (main never sent the key);</li>
 *   <li>Anthropic ({@code /messages}): drop {@code "stream": false}; a message whose
 *       {@code content} is a single text block becomes the plain string main sent;</li>
 *   <li>Ollama ({@code /api/chat}): drop the empty {@code "tools": []}.</li>
 * </ul>
 * Everything else is passed through untouched (non-POST, non-JSON, other paths, a body that
 * does not parse). Pinned by {@code MainWireBodyInterceptorTest}.
 */
public final class MainWireBodyInterceptor implements ClientHttpRequestInterceptor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ProviderKind kind;

    public MainWireBodyInterceptor(ProviderKind kind) {
        this.kind = kind;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        if (request.getMethod() != HttpMethod.POST || body == null || body.length == 0 || !isJson(request)
                || !request.getURI().getPath().endsWith(chatPath())) {
            return execution.execute(request, body);
        }
        byte[] rewritten = rewrite(body);
        if (rewritten != body) {
            request.getHeaders().setContentLength(rewritten.length);
        }
        return execution.execute(request, rewritten);
    }

    private String chatPath() {
        return switch (kind) {
            case OPENAI_COMPATIBLE -> "/chat/completions";
            case ANTHROPIC -> "/messages";
            case OLLAMA -> "/api/chat";
            case GEMINI -> "\u0000"; // the genai SDK does not use RestClient; never matches
        };
    }

    private static boolean isJson(HttpRequest request) {
        MediaType type = request.getHeaders().getContentType();
        return type == null || MediaType.APPLICATION_JSON.isCompatibleWith(type);
    }

    /** The main-shaped body, or {@code body} itself when nothing changes or it does not parse. */
    byte[] rewrite(byte[] body) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (IOException e) {
            return body;
        }
        if (!(root instanceof ObjectNode obj)) {
            return body;
        }
        boolean changed = false;
        switch (kind) {
            case OPENAI_COMPATIBLE -> changed = dropFalseStream(obj);
            case ANTHROPIC -> {
                changed = dropFalseStream(obj);
                if (obj.get("messages") instanceof ArrayNode messages) {
                    for (JsonNode m : messages) {
                        if (m instanceof ObjectNode msg && msg.get("content") instanceof ArrayNode blocks
                                && blocks.size() == 1 && isTextBlock(blocks.get(0))) {
                            msg.set("content", blocks.get(0).get("text"));
                            changed = true;
                        }
                    }
                }
            }
            case OLLAMA -> {
                if (obj.get("tools") instanceof ArrayNode tools && tools.isEmpty()) {
                    obj.remove("tools");
                    changed = true;
                }
            }
            case GEMINI -> { }
        }
        if (!changed) {
            return body;
        }
        try {
            return MAPPER.writeValueAsBytes(obj);
        } catch (IOException e) {
            return body;
        }
    }

    private static boolean dropFalseStream(ObjectNode obj) {
        JsonNode stream = obj.get("stream");
        if (stream != null && stream.isBoolean() && !stream.booleanValue()) {
            obj.remove("stream");
            return true;
        }
        return false;
    }

    private static boolean isTextBlock(JsonNode block) {
        return block instanceof ObjectNode b && b.size() == 2 && "text".equals(b.path("type").asText(null))
                && b.get("text") != null && b.get("text").isTextual();
    }
}
