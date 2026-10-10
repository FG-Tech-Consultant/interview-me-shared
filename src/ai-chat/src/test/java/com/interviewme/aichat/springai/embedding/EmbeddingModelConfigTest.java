package com.interviewme.aichat.springai.embedding;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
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
 * Spec 053 S-011 — {@link EmbeddingModelConfig} picks the embedding model under main's
 * conditions, exposes the {@link EmbeddingClient} port only when a model exists, and the
 * OpenAI model posts to {@code <base>/embeddings} without a {@code dimensions} parameter (as c40dbcf).
 */
class EmbeddingModelConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    @Import(EmbeddingModelConfig.class)
    static class Wiring {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class);

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void nothingConfigured_noModel_noPort() {
        runner.run(ctx -> {
            assertThat(ctx.getBeansOfType(EmbeddingModel.class)).isEmpty();
            assertThat(ctx.getBeansOfType(EmbeddingClient.class)).isEmpty();
        });
    }

    @Test
    void ollamaOnly_ollamaModel() {
        runner.withPropertyValues("ai.ollama.base-url=http://127.0.0.1:1").run(ctx -> {
            assertThat(ctx.getBean(EmbeddingModel.class)).isInstanceOf(WireCompatibleEmbeddingModel.class)
                    .hasFieldOrPropertyWithValue("dialect", WireCompatibleEmbeddingModel.Dialect.OLLAMA);
            assertThat(ctx.getBean(EmbeddingClient.class)).isInstanceOf(EmbeddingClientPortAdapter.class);
        });
    }

    @Test
    void openAiKey_winsOverOllama_unlessProviderIsOllama() {
        runner.withPropertyValues("ai.openai.api-key=sk-synthetic", "ai.ollama.base-url=http://127.0.0.1:1")
            .run(ctx -> assertThat(ctx.getBean(EmbeddingModel.class))
                    .hasFieldOrPropertyWithValue("dialect", WireCompatibleEmbeddingModel.Dialect.OPENAI));
        runner.withPropertyValues("ai.openai.api-key=sk-synthetic", "ai.ollama.base-url=http://127.0.0.1:1",
                "ai.embedding.provider=ollama")
            .run(ctx -> assertThat(ctx.getBean(EmbeddingModel.class))
                    .hasFieldOrPropertyWithValue("dialect", WireCompatibleEmbeddingModel.Dialect.OLLAMA));
    }

    @Test
    void openAi_sendsMainsBody_toBaseEmbeddings() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        List<String> bodies = new CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            paths.add(ex.getRequestURI().getPath());
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            StringBuilder vec = new StringBuilder();
            for (int i = 0; i < 768; i++) vec.append(i == 0 ? "" : ",").append("0.01");
            byte[] body = ("{\"object\":\"list\",\"data\":[{\"object\":\"embedding\",\"index\":0,\"embedding\":["
                    + vec + "]}],\"model\":\"m\",\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";

        runner.withPropertyValues("ai.openai.api-key=sk-synthetic", "ai.openai.base-url=" + base,
                "ai.openai.embedding-model=text-embedding-3-small")
            .run(ctx -> {
                float[] v = ctx.getBean(EmbeddingClient.class).embed("search_query: alpha");
                assertThat(v).hasSize(768);
            });

        assertThat(paths).containsExactly("/v1/embeddings");
        // c40dbcf's body: model + input as a plain string; no dimensions, no encoding_format.
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(bodies.get(0)))
                .isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                        "{\"model\":\"text-embedding-3-small\",\"input\":\"search_query: alpha\"}"));
    }

    @Test
    void ollama_sendsMainsBody_singleTextAsString_batchAsList() throws Exception {
        List<String> bodies = new CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/embed", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"model\":\"m\",\"embeddings\":[[0.5,0.25],[0.125,1.0]]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        runner.withPropertyValues("ai.ollama.base-url=" + base, "ai.ollama.embedding-model=nomic-embed-text")
            .run(ctx -> {
                EmbeddingClient client = ctx.getBean(EmbeddingClient.class);
                assertThat(client.embed("search_document: alpha")).containsExactly(0.5f, 0.25f);
                assertThat(client.embedBatch(List.of("a", "b"))).hasSize(2);
            });

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(mapper.readTree(bodies.get(0))).isEqualTo(mapper.readTree(
                "{\"model\":\"nomic-embed-text\",\"input\":\"search_document: alpha\",\"keep_alive\":\"10m\"}"));
        assertThat(mapper.readTree(bodies.get(1))).isEqualTo(mapper.readTree(
                "{\"model\":\"nomic-embed-text\",\"input\":[\"a\",\"b\"],\"keep_alive\":\"10m\"}"));
    }
}
