package com.interviewme.aichat.springai.byok;

import com.interviewme.aichat.byok.ByokConnectionProbe;
import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.contract.OpenAiStubServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Spec 053 S-010 — BYOK end to end over real HTTP (in-process OpenAI stub): the router's
 * {@code completeWithByokModel} tags the call {@code BYOK_USER} and tracks it under the
 * BYOK provider label, and the test-connection probe surfaces provider failures as the
 * Spring HTTP exceptions its caller maps to UI error codes.
 */
class ByokRouterPathTest {

    private OpenAiStubServer stub;

    @AfterEach
    void stop() {
        if (stub != null) stub.close();
    }

    @Test
    void completeWithByokModel_isTrackedAsByokUser() {
        stub = OpenAiStubServer.start().enqueue(OpenAiStubServer.completion("byok answer", 12, 3, 15));
        LlmUsageTrackingService tracking = mock(LlmUsageTrackingService.class);
        AiProperties props = new AiProperties();
        LlmRouterService router = new LlmRouterService(new ChatModelRegistry(List.of(), props), props, tracking,
                mock(ApplicationEventPublisher.class), 4, 1000L);

        LlmCompletionResult r = router.completeWithByokModel(1L, 10L, "SALARY_SUGGESTION",
                ByokModelSpec.of("custom-openai", stub.baseUrl(), "user-model", "sk-synthetic"),
                "sys", List.of(new LlmChatMessage("user", "hi")));

        assertThat(r.source()).isEqualTo(LlmSource.BYOK_USER);
        assertThat(r.response().content()).isEqualTo("byok answer");
        assertThat(r.response().provider()).isEqualTo("custom-openai");
        assertThat(r.response().model()).isEqualTo("user-model");
        assertThat(r.response().inputTokens()).isEqualTo(12);
        assertThat(stub.requestBodies().get(0)).contains("\"user-model\"");
        verify(tracking, times(1)).track(eq(1L), eq(10L), eq(LlmSource.BYOK_USER), eq("custom-openai"),
                eq("user-model"), eq("SALARY_SUGGESTION"), any(), anyLong());
    }

    @Test
    void completeWithByokModel_failure_isLlmUnavailable() {
        stub = OpenAiStubServer.start().enqueue(OpenAiStubServer.error(401, "authentication_error", "bad key"));
        AiProperties props = new AiProperties();
        LlmRouterService router = new LlmRouterService(new ChatModelRegistry(List.of(), props), props,
                mock(LlmUsageTrackingService.class), mock(ApplicationEventPublisher.class), 4, 1000L);

        assertThatThrownBy(() -> router.completeWithByokModel(1L, 10L, "X",
                ByokModelSpec.of("custom-openai", stub.baseUrl(), "m", "sk-synthetic"), "sys",
                List.of(new LlmChatMessage("user", "hi"))))
                .isInstanceOf(LlmUnavailableException.class)
                .hasRootCauseInstanceOf(org.springframework.ai.retry.NonTransientAiException.class);
    }

    @Test
    void probe_success() {
        stub = OpenAiStubServer.start().enqueue(OpenAiStubServer.completion("OK", 5, 1, 6));

        ByokConnectionProbe.Result probe = new ByokConnectionProbe().probe(
                ByokModelSpec.of("custom-openai", stub.baseUrl(), "m", "sk-synthetic"), "Reply with exactly: OK", "ping", 8);
        LlmResponse r = probe.response();
        assertThat(probe.latencyMs()).isEqualTo(r.latencyMs());

        assertThat(r.content()).isEqualTo("OK");
        assertThat(r.provider()).isEqualTo("custom-openai");
        assertThat(stub.requestBodies().get(0)).contains("\"max_tokens\":8");
    }

    @Test
    void probe_mapsProviderStatusesToSpringHttpExceptions() {
        stub = OpenAiStubServer.start()
                .enqueue(OpenAiStubServer.error(401, "authentication_error", "bad key"))
                .enqueue(OpenAiStubServer.error(404, "not_found_error", "no model"))
                .enqueue(OpenAiStubServer.error(429, "rate_limit_error", "slow"))
                .enqueue(OpenAiStubServer.error(500, "server_error", "boom"));
        ByokModelSpec spec = ByokModelSpec.of("custom-openai", stub.baseUrl(), "m", "sk-synthetic");
        ByokConnectionProbe probe = new ByokConnectionProbe();

        assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.Unauthorized.class);
        assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.TooManyRequests.class);
        assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    void probe_unreachable_isARestClientException() {
        ByokModelSpec spec = ByokModelSpec.of("custom-openai", OpenAiStubServer.unreachableBaseUrl(), "m", "sk-synthetic");

        assertThatThrownBy(() -> new ByokConnectionProbe().probe(spec, "s", "ping", 8))
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void probe_unknownProvider_isIllegalArgument() {
        assertThatThrownBy(() -> new ByokConnectionProbe().probe(ByokModelSpec.of("nope", null, "m", "k"), "s", "p", 8))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
