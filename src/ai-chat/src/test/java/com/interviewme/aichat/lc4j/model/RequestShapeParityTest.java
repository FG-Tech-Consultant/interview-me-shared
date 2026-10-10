package com.interviewme.aichat.lc4j.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 (owner review 1.1.0) — the provider models built by {@link ProviderModelFactory} send
 * exactly the request bodies c40dbcf's hand-written RestClient clients sent (as parsed JSON; the
 * expected bodies are transcribed from the pre-053 {@code OpenAiLlmClient}, {@code ClaudeLlmClient},
 * {@code GeminiLlmClient} and {@code OllamaLlmClient}). Synthetic data, local stub server.
 */
class RequestShapeParityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    record Captured(String path, String query, Map<String, List<String>> headers, JsonNode body) {
    }

    private HttpServer server;
    private final List<Captured> captured = new ArrayList<>();
    private String base;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.add(new Captured(ex.getRequestURI().getPath(), ex.getRequestURI().getRawQuery(),
                    ex.getRequestHeaders(), MAPPER.readTree(body)));
            byte[] r = "{}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(500, r.length);
            ex.getResponseBody().write(r);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static ChatRequest request() {
        return ChatRequest.builder()
                .messages(SystemMessage.from("SYS"), UserMessage.from("q1"), AiMessage.from("a1"), UserMessage.from("q2"))
                .maxOutputTokens(800).temperature(0.3).modelName("m").build();
    }

    private Captured send(ChatModel model) {
        try {
            model.chat(request());
        } catch (RuntimeException expected) {
            // the stub answers 500; only the request matters
        }
        assertThat(captured).hasSize(1);
        return captured.get(0);
    }

    private static JsonNode json(String s) throws Exception {
        return MAPPER.readTree(s);
    }

    @Test
    void openAi_isMainsBody() throws Exception {
        Captured c = send(ProviderModelFactory.openAi(base + "/v1", "k", "m", List.of()));

        assertThat(c.path()).isEqualTo("/v1/chat/completions");
        assertThat(c.body()).isEqualTo(json("""
                {"model":"m","messages":[{"role":"system","content":"SYS"},{"role":"user","content":"q1"},
                 {"role":"assistant","content":"a1"},{"role":"user","content":"q2"}],"max_tokens":800,"temperature":0.3}"""));
    }

    @Test
    void anthropic_isMainsBody() throws Exception {
        Captured c = send(ProviderModelFactory.anthropic(base + "/v1", "k", "m", List.of()));

        assertThat(c.path()).isEqualTo("/v1/messages");
        assertThat(c.headers().get("X-api-key")).containsExactly("k");
        assertThat(c.headers().get("Anthropic-version")).containsExactly("2023-06-01");
        assertThat(c.body()).isEqualTo(json("""
                {"model":"m","system":"SYS","messages":[{"role":"user","content":"q1"},
                 {"role":"assistant","content":"a1"},{"role":"user","content":"q2"}],"max_tokens":800,"temperature":0.3}"""));
    }

    @Test
    void gemini_isMainsBody_withTheKeyAsQueryParameter() throws Exception {
        Captured c = send(ProviderModelFactory.gemini(base + "/v1beta", "k", "m", List.of()));

        assertThat(c.path()).isEqualTo("/v1beta/models/m:generateContent");
        assertThat(c.query()).isEqualTo("key=k");
        assertThat(c.headers()).doesNotContainKey("X-goog-api-key");
        assertThat(c.body()).isEqualTo(json("""
                {"contents":[{"role":"user","parts":[{"text":"q1"}]},{"role":"model","parts":[{"text":"a1"}]},
                 {"role":"user","parts":[{"text":"q2"}]}],"systemInstruction":{"parts":[{"text":"SYS"}]},
                 "generationConfig":{"maxOutputTokens":800,"temperature":0.3}}"""));
    }

    @Test
    void ollama_isMainsBody() throws Exception {
        Captured c = send(ProviderModelFactory.ollama(base, "m", List.of()));

        assertThat(c.path()).isEqualTo("/api/chat");
        assertThat(c.body()).isEqualTo(json("""
                {"model":"m","messages":[{"role":"system","content":"SYS"},{"role":"user","content":"q1"},
                 {"role":"assistant","content":"a1"},{"role":"user","content":"q2"}],"stream":false,
                 "options":{"num_predict":800,"temperature":0.3,"num_ctx":16384}}"""));
    }
}
