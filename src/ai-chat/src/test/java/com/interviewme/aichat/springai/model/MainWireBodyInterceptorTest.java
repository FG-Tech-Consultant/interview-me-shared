package com.interviewme.aichat.springai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 C-021 — the chat request body each Spring AI model puts on the wire equals the
 * body {@code c40dbcf}'s hand-written client built for the same request (as JSON trees: the
 * same keys and values; key order is irrelevant on the wire). The expected bodies below are
 * built exactly like main's {@code OpenAiLlmClient} / {@code ClaudeLlmClient} /
 * {@code OllamaLlmClient} did. Synthetic data only.
 */
class MainWireBodyInterceptorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final LlmRequest REQUEST = new LlmRequest("System for Candidate Alpha",
            List.of(new LlmChatMessage("user", "q1"), new LlmChatMessage("assistant", "a1"),
                    new LlmChatMessage("user", "q2")), 800, 0.3, null);

    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String path = ex.getRequestURI().getPath();
            String resp;
            if (path.endsWith("/messages")) {
                resp = "{\"id\":\"x\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"m\",\"content\":"
                        + "[{\"type\":\"text\",\"text\":\"ok\"}],\"stop_reason\":\"end_turn\","
                        + "\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}";
            } else if (path.endsWith("/api/chat")) {
                resp = "{\"model\":\"m\",\"created_at\":\"2026-01-01T00:00:00Z\",\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"ok\"},\"done\":true,\"eval_count\":1,\"prompt_eval_count\":1}";
            } else {
                resp = "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{\"index\":0,"
                        + "\"message\":{\"role\":\"assistant\",\"content\":\"ok\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
            }
            byte[] b = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(b);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static final ProviderModelFactory.ChatDefaults DEFAULTS = new ProviderModelFactory.ChatDefaults(800, 0.3);

    private static List<Map<String, Object>> messages(boolean withSystem) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (withSystem) out.add(Map.of("role", "system", "content", REQUEST.systemPrompt()));
        for (LlmChatMessage m : REQUEST.messages()) out.add(Map.of("role", m.role(), "content", m.content()));
        return out;
    }

    private JsonNode sent() throws Exception {
        assertThat(bodies).hasSize(1);
        return MAPPER.readTree(bodies.get(0));
    }

    @Test
    void openAiCompatible_isMainsBody() throws Exception {
        ProviderModelFactory.openAi(base + "/v1", "k", "claude-sonnet-5", DEFAULTS, RestClient.builder())
                .call(LlmMessageMapper.toPrompt(REQUEST));

        Map<String, Object> main = new LinkedHashMap<>();
        main.put("model", "claude-sonnet-5");
        main.put("messages", messages(true));
        main.put("max_tokens", 800);
        main.put("temperature", 0.3);
        assertThat(sent()).isEqualTo(MAPPER.valueToTree(main));
    }

    @Test
    void anthropic_isMainsBody() throws Exception {
        ProviderModelFactory.anthropic(base + "/v1", "k", "claude-x", DEFAULTS, RestClient.builder())
                .call(LlmMessageMapper.toPrompt(REQUEST));

        Map<String, Object> main = new LinkedHashMap<>();
        main.put("model", "claude-x");
        main.put("system", REQUEST.systemPrompt());
        main.put("messages", messages(false));
        main.put("max_tokens", 800);
        main.put("temperature", 0.3);
        assertThat(sent()).isEqualTo(MAPPER.valueToTree(main));
    }

    @Test
    void ollama_isMainsBody() throws Exception {
        ProviderModelFactory.ollama(base, "llama-x", DEFAULTS, RestClient.builder())
                .call(LlmMessageMapper.toPrompt(REQUEST));

        Map<String, Object> main = new LinkedHashMap<>();
        main.put("model", "llama-x");
        main.put("messages", messages(true));
        main.put("stream", false);
        main.put("options", Map.of("num_predict", 800, "temperature", 0.3, "num_ctx", 16384));
        assertThat(sent()).isEqualTo(MAPPER.valueToTree(main));
    }

    @Test
    void otherBodiesPassThroughUntouched() {
        MainWireBodyInterceptor openAi = new MainWireBodyInterceptor(ProviderKind.OPENAI_COMPATIBLE);
        byte[] streaming = "{\"stream\":true,\"model\":\"m\"}".getBytes(StandardCharsets.UTF_8);
        byte[] notJson = "not json".getBytes(StandardCharsets.UTF_8);
        assertThat(openAi.rewrite(streaming)).isSameAs(streaming);
        assertThat(openAi.rewrite(notJson)).isSameAs(notJson);
        byte[] twoBlocks = ("{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"a\"},"
                + "{\"type\":\"text\",\"text\":\"b\"}]}]}").getBytes(StandardCharsets.UTF_8);
        assertThat(new MainWireBodyInterceptor(ProviderKind.ANTHROPIC).rewrite(twoBlocks)).isSameAs(twoBlocks);
    }
}
