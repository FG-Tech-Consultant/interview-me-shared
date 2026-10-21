package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmClientRegistry;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.observability.ContentMasker;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.observability.Pseudonymizer;
import com.interviewme.aichat.observability.TraceInfo;
import com.interviewme.aichat.observability.langfuse.LangfuseApiClient;
import com.interviewme.aichat.observability.langfuse.LangfuseObservability;
import com.interviewme.aichat.observability.langfuse.LangfuseProperties;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * impl/langfuse — the Spec 048 failover path as Langfuse would show it: one generation per
 * attempt (the failed one at level ERROR), a WARNING {@code llm.failover} event between
 * them, all inside the caller's trace. The enforcement ledger still gets exactly one row
 * (the successful attempt) — unchanged from main.
 */
class LlmRouterServiceLangfuseTraceTest {

    private InMemorySpanExporter exporter;
    private SdkTracerProvider tracerProvider;
    private LangfuseObservability observability;
    private LlmClient codex;
    private LlmClient openai;
    private LlmUsageTrackingService ledger;
    private AiProperties aiProperties;

    @BeforeEach
    void setUp() {
        exporter = InMemorySpanExporter.create();
        tracerProvider = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        LlmPricingService pricing = mock(LlmPricingService.class);
        when(pricing.estimate(anyString(), anyInt(), anyInt())).thenReturn(CostEstimate.unpriced("m"));
        LangfuseProperties props = new LangfuseProperties();
        observability = new LangfuseObservability(tracerProvider.get("test"), props,
            new ContentMasker(ContentMasker.Mode.MASKED, 10_000),
            new Pseudonymizer("test-key-test-key-test-key-test-key-0001"), pricing, mock(LangfuseApiClient.class));

        codex = mock(LlmClient.class);
        when(codex.getProvider()).thenReturn("codex");
        when(codex.getModel()).thenReturn("gpt-5-codex");
        openai = mock(LlmClient.class);
        when(openai.getProvider()).thenReturn("openai");
        when(openai.getModel()).thenReturn("claude-sonnet-5");

        ledger = mock(LlmUsageTrackingService.class);
        aiProperties = new AiProperties();
        aiProperties.setDefaultProvider("codex");
        aiProperties.getRouting().setEnabled(true);
        aiProperties.getRouting().setProviders(List.of("codex", "openai"));
        aiProperties.getRouting().setFailoverEnabled(true);
    }

    @AfterEach
    void tearDown() {
        tracerProvider.close();
    }

    @Test
    void failover_isTwoGenerationsAndAWarningEvent_insideTheTurnTrace() {
        when(codex.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "bad gateway", null, null, null));
        when(openai.complete(any())).thenReturn(new LlmResponse("ok", 900, 50, 950, "openai", "claude-sonnet-5", 1200));
        LlmRouterService router = new LlmRouterService(
            new LlmClientRegistry(Map.of("codex", codex, "openai", openai), aiProperties),
            aiProperties, ledger, mock(ApplicationEventPublisher.class), observability, 8, 1000L);

        try (ObservedSpan turn = observability.startTrace("public-profile-chat", TraceInfo.of("PROFILE"))) {
            router.completeWithRequestAudited(1L, null, "PROFILE_CHAT", null, null, "sys",
                List.of(new LlmChatMessage("user", "q")));
        }

        List<SpanData> spans = exporter.getFinishedSpanItems().stream()
            .sorted(Comparator.comparingLong(SpanData::getStartEpochNanos)).toList();
        SpanData turn = spans.stream().filter(s -> s.getName().equals("public-profile-chat")).findFirst().orElseThrow();
        List<SpanData> generations = spans.stream().filter(s -> s.getName().equals("llm.profile_chat")).toList();
        SpanData failover = spans.stream().filter(s -> s.getName().equals("llm.failover")).findFirst().orElseThrow();

        assertThat(generations).hasSize(2);
        assertThat(spans).allMatch(s -> s.getTraceId().equals(turn.getTraceId()));
        assertThat(generations).allMatch(g -> g.getParentSpanId().equals(turn.getSpanId()));

        SpanData failed = generations.get(0);
        assertThat(attr(failed, "langfuse.observation.metadata.provider")).isEqualTo("codex");
        assertThat(attr(failed, "langfuse.observation.level")).isEqualTo("ERROR");
        assertThat(attr(failed, "langfuse.observation.metadata.error_category")).isEqualTo("SERVER");
        assertThat(failed.getAttributes().get(AttributeKey.longKey("langfuse.observation.metadata.attempt"))).isEqualTo(1L);

        SpanData ok = generations.get(1);
        assertThat(attr(ok, "langfuse.observation.metadata.provider")).isEqualTo("openai");
        assertThat(attr(ok, "langfuse.observation.level")).isNull();
        assertThat(attr(ok, "langfuse.observation.usage_details")).isEqualTo("{\"input\":900,\"output\":50,\"total\":950}");
        assertThat(ok.getAttributes().get(AttributeKey.longKey("langfuse.observation.metadata.attempt"))).isEqualTo(2L);
        assertThat(ok.getAttributes().get(AttributeKey.longKey("langfuse.observation.metadata.gate_wait_ms"))).isNotNull();

        assertThat(attr(failover, "langfuse.observation.level")).isEqualTo("WARNING");
        assertThat(attr(failover, "langfuse.observation.metadata.to_provider")).isEqualTo("openai");

        // Ledger: one row, for the attempt that actually produced tokens.
        verify(ledger, times(1)).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    private static String attr(SpanData s, String key) {
        return s.getAttributes().get(AttributeKey.stringKey(key));
    }
}
