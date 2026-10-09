package com.interviewme.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Spec 053 REQ-006 — an in-process OpenAI-compatible HTTP endpoint (JDK {@code HttpServer},
 * loopback only, no Docker) that answers {@code POST .../chat/completions} with scripted
 * replies. The platform talks to the claude-proxy bridge over exactly this protocol, so
 * the router contract tests drive every branch's real HTTP client (hand-rolled
 * {@code RestClient} on main, the framework's OpenAI model on the impl branches) through
 * the same wire bytes: same success bodies, same 429/401/500 statuses, same garbage.
 *
 * <p>Byte-identical on every branch. The per-branch wiring lives in
 * {@code contract/support/RouterFixtures}.
 */
public final class OpenAiStubServer implements AutoCloseable {

    /** One scripted HTTP reply. */
    public record Reply(int status, String contentType, String body) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final ConcurrentLinkedDeque<Reply> script = new ConcurrentLinkedDeque<>();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();

    private OpenAiStubServer(HttpServer server) {
        this.server = server;
    }

    public static OpenAiStubServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            OpenAiStubServer stub = new OpenAiStubServer(server);
            server.createContext("/", stub::handle);
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the OpenAI stub", e);
        }
    }

    /** Base URL in OpenAI style ({@code http://127.0.0.1:<port>/v1}); the client appends {@code /chat/completions}. */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    /** A loopback URL on a port nothing listens on (connection refused, fast). */
    public static String unreachableBaseUrl() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/v1";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Queues one reply; replies are served in order, one per request. */
    public OpenAiStubServer enqueue(Reply reply) {
        script.addLast(reply);
        return this;
    }

    /** Raw JSON bodies the stub received, in order. */
    public List<String> requestBodies() {
        return new ArrayList<>(requestBodies);
    }

    // ── reply builders ──────────────────────────────────────────────────────

    /** A normal completion. Any usage field may be null (omitted); all null = no usage object. */
    public static Reply completion(String content, Integer promptTokens, Integer completionTokens, Integer totalTokens) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);
        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "chatcmpl-contract");
        body.put("object", "chat.completion");
        body.put("created", 1_700_000_000);
        body.put("model", "contract-model");
        body.put("choices", List.of(choice));
        if (promptTokens != null || completionTokens != null || totalTokens != null) {
            Map<String, Object> usage = new LinkedHashMap<>();
            if (promptTokens != null) usage.put("prompt_tokens", promptTokens);
            if (completionTokens != null) usage.put("completion_tokens", completionTokens);
            if (totalTokens != null) usage.put("total_tokens", totalTokens);
            body.put("usage", usage);
        }
        try {
            return new Reply(200, "application/json", JSON.writeValueAsString(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** An OpenAI-style error envelope with the given HTTP status. */
    public static Reply error(int status, String type, String message) {
        String body = "{\"error\":{\"message\":\"" + message + "\",\"type\":\"" + type + "\",\"code\":null}}";
        return new Reply(status, "application/json", body);
    }

    /** HTTP 200 whose body is not a completion at all (a proxy hiccup page). */
    public static Reply garbage() {
        return new Reply(200, "application/json", "<html>upstream hiccup</html>");
    }

    // ── server ──────────────────────────────────────────────────────────────

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Reply reply;
            if (!"POST".equals(exchange.getRequestMethod())
                    || !exchange.getRequestURI().getPath().endsWith("/chat/completions")) {
                reply = error(404, "not_found", "unknown path " + exchange.getRequestURI().getPath());
            } else {
                requestBodies.add(body);
                Reply next = script.pollFirst();
                reply = next != null ? next : error(500, "server_error", "no scripted reply left");
            }
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", reply.contentType());
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
