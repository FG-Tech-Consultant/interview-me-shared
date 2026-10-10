package com.interviewme.byok.service;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.Mockito.mock;

/**
 * Spec 053 C-021 — a BYOK provider failure over real HTTP gets the same UI error code as on
 * {@code c40dbcf}: the code is computed from the exception message text, so the exception
 * the Spring AI path throws must carry main's message (Spring's
 * {@code HttpClientErrorException} {@code "403 Forbidden: <body>"}, not Spring AI's
 * {@code "403 - <body>"}). Expected = {@code mapErrorCode} over the exception main's
 * {@code RestClient.retrieve()} produced for the same response. Synthetic data only.
 */
class ByokErrorCodeWireParityTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @ParameterizedTest
    @CsvSource({"401", "403", "404", "429", "400", "422", "500", "502", "503"})
    void sameCodeAsMain(int status) throws Exception {
        String body = "{\"error\":{\"message\":\"synthetic provider error\",\"type\":\"invalid_request_error\"}}";
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status, b.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(b);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        AiProperties props = new AiProperties();
        LlmRouterService router = new LlmRouterService(new ChatModelRegistry(List.of(), props), props,
                mock(LlmUsageTrackingService.class), mock(ApplicationEventPublisher.class), 4, 1000L);
        RuntimeException actual = null;
        try {
            router.completeWithByokModel(1L, 10L, "X", ByokModelSpec.of("custom-openai", base, "m", "sk-synthetic"),
                    "sys", List.of(new LlmChatMessage("user", "hi")));
        } catch (RuntimeException e) {
            actual = e;
        }
        // What main's BYOK client got: a plain RestClient POST with retrieve() (default status handling).
        RuntimeException mainCause = null;
        try {
            org.springframework.web.client.RestClient.builder().baseUrl(base).build().post()
                    .uri("/chat/completions").body(java.util.Map.of("model", "m")).retrieve().body(java.util.Map.class);
        } catch (RuntimeException e) {
            mainCause = e;
        }
        LlmUnavailableException main = new LlmUnavailableException("AI service temporarily unavailable", mainCause);
        org.assertj.core.api.Assertions.assertThat(actual).isInstanceOf(LlmUnavailableException.class);
        org.assertj.core.api.Assertions.assertThat(actual.getCause()).isInstanceOf(mainCause.getClass())
                .hasMessage(mainCause.getMessage());
        org.assertj.core.api.Assertions.assertThat(ByokAwareLlmRouter.mapErrorCode(actual))
                .isEqualTo(ByokAwareLlmRouter.mapErrorCode(main));
    }

}
