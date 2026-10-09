package com.interviewme.aichat.springai.model;

import com.interviewme.aichat.config.AiProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 S-013 — {@link ChatModelRegistryConfig} + {@link ChatModelRegistry} in a real
 * (minimal) Spring context: one model per configured provider, none when the keys are
 * absent, extra providers on the OpenAI protocol, and the claude-proxy URL shape (a base that
 * already ends in {@code /v1} must not become {@code /v1/v1/chat/completions}).
 */
class SpringAiChatModelRegistryConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    @Import({ChatModelRegistryConfig.class, ChatModelRegistry.class})
    static class Wiring {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class);

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void noKeys_noModels_noConnection() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBeansOfType(ProviderChatModel.class)).isEmpty();
            assertThat(ctx.getBeansOfType(ChatModel.class)).isEmpty();
            assertThat(ctx.getBean(ChatModelRegistry.class).providerNames()).isEmpty();
        });
    }

    @Test
    void eachKeyCreatesItsProvider_inMainOrder() {
        runner.withPropertyValues(
                "ai.openai.api-key=sk-synthetic",
                "ai.claude.api-key=synthetic-claude",
                "ai.gemini.api-key=synthetic-gemini",
                "ai.ollama.base-url=http://127.0.0.1:1")
            .run(ctx -> {
                ChatModelRegistry registry = ctx.getBean(ChatModelRegistry.class);
                assertThat(registry.providerNames()).containsExactly("claude", "gemini", "ollama", "openai");
                assertThat(registry.get("openai")).isInstanceOf(OpenAiChatModel.class);
                assertThat(registry.get("claude")).isInstanceOf(AnthropicChatModel.class);
                assertThat(registry.get("gemini")).isInstanceOf(GoogleGenAiChatModel.class);
                assertThat(registry.get("ollama")).isInstanceOf(OllamaChatModel.class);
                assertThat(registry.info("openai").baseUrl()).isEqualTo("https://api.openai.com/v1");
                assertThat(registry.info("openai").model()).isEqualTo("gpt-4o-mini");
                assertThat(registry.info("claude").kind()).isEqualTo(ProviderKind.ANTHROPIC);
                // Provider models are wrapped, never bare ChatModel beans.
                assertThat(ctx.getBeansOfType(ChatModel.class)).isEmpty();
            });
    }

    @Test
    void onlyOllama() {
        runner.withPropertyValues("ai.ollama.base-url=http://127.0.0.1:1", "ai.ollama.chat-model=qwen-test")
            .run(ctx -> {
                ChatModelRegistry registry = ctx.getBean(ChatModelRegistry.class);
                assertThat(registry.providerNames()).containsExactly("ollama");
                assertThat(registry.info("ollama").model()).isEqualTo("qwen-test");
                assertThat(registry.has("openai")).isFalse();
            });
    }

    @Test
    void extraProviders_registeredOnOpenAiProtocol_builtInWins_blankSkipped() {
        runner.withPropertyValues(
                "ai.openai.api-key=sk-synthetic",
                "ai.extra-providers.codex.base-url=http://127.0.0.1:2/v1",
                "ai.extra-providers.codex.chat-model=codex-test",
                "ai.extra-providers.openai.base-url=http://127.0.0.1:3/v1",
                "ai.extra-providers.empty.chat-model=x")
            .run(ctx -> {
                ChatModelRegistry registry = ctx.getBean(ChatModelRegistry.class);
                assertThat(registry.providerNames()).containsExactly("openai", "codex");
                assertThat(registry.get("codex")).isInstanceOf(OpenAiChatModel.class);
                assertThat(registry.info("codex").model()).isEqualTo("codex-test");
                assertThat(registry.info("openai").baseUrl()).isEqualTo("https://api.openai.com/v1");
            });
    }

    @Test
    void claudeProxyBase_endingInV1_postsToV1ChatCompletions() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        List<String> auth = new CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            paths.add(ex.getRequestURI().getPath());
            auth.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            ex.getRequestBody().readAllBytes();
            byte[] body = ("{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\","
                    + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"pong\"},"
                    + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1,"
                    + "\"total_tokens\":4}}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";

        runner.withPropertyValues("ai.openai.api-key=not-needed", "ai.openai.base-url=" + base,
                "ai.openai.chat-model=claude-sonnet-5")
            .run(ctx -> {
                ChatResponse r = ctx.getBean(ChatModelRegistry.class).get("openai").call(new Prompt("ping"));
                assertThat(r.getResult().getOutput().getText()).isEqualTo("pong");
            });

        assertThat(paths).containsExactly("/v1/chat/completions");
        assertThat(auth).containsExactly("Bearer not-needed");
    }

    @Test
    void geminiBase_splitsHostAndApiVersion() {
        assertThat(ProviderModelFactory.splitApiVersion("https://generativelanguage.googleapis.com/v1beta"))
                .containsExactly("https://generativelanguage.googleapis.com/", "v1beta");
        assertThat(ProviderModelFactory.splitApiVersion("http://gemini.test/proxy"))
                .containsExactly("http://gemini.test/proxy/", null);
        assertThat(ProviderModelFactory.splitApiVersion(null)).containsExactly(null, null);
    }

    @Test
    void httpTimeoutParse_fallsBackOnGarbage() {
        assertThat(HttpTimeouts.parse("1500", 5L)).isEqualTo(1500L);
        assertThat(HttpTimeouts.parse("x", 5L)).isEqualTo(5L);
        assertThat(HttpTimeouts.parse(null, 5L)).isEqualTo(5L);
    }
}
