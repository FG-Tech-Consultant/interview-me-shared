package com.interviewme.aichat.observability.langfuse;

import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.observability.ContentMasker;
import com.interviewme.aichat.observability.GenerationInfo;
import com.interviewme.aichat.observability.ObservationLevel;
import com.interviewme.aichat.observability.ObservationType;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.observability.Pseudonymizer;
import com.interviewme.aichat.observability.TraceInfo;
import com.interviewme.aichat.observability.TraceRef;
import com.interviewme.aichat.service.LlmPricingService;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * impl/langfuse — asserts the span tree and the Langfuse attribute mapping that the OTLP
 * exporter would ship. Uses an in-memory exporter: no network, no Langfuse needed.
 * All content is synthetic.
 */
class LangfuseObservabilityTest {

    private static final String KEY = "test-key-test-key-test-key-test-key-0001";
    private static final String TOKEN = "0f4b3c2a-1111-2222-3333-444455556666";

    private InMemorySpanExporter exporter;
    private SdkTracerProvider tracerProvider;
    private LlmPricingService pricing;
    private LangfuseApiClient api;
    private LangfuseProperties props;

    @BeforeEach
    void setUp() {
        exporter = InMemorySpanExporter.create();
        tracerProvider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build();
        pricing = mock(LlmPricingService.class);
        api = mock(LangfuseApiClient.class);
        props = new LangfuseProperties();
        props.setEnvironment("test");
        props.setRelease("9.9.9");
    }

    @AfterEach
    void tearDown() {
        tracerProvider.close();
    }

    private LangfuseObservability observability(ContentMasker.Mode mode) {
        return new LangfuseObservability(tracerProvider.get("test"), props, new ContentMasker(mode, 10_000),
            new Pseudonymizer(KEY), pricing, api);
    }

    private SpanData span(String name) {
        return exporter.getFinishedSpanItems().stream()
            .filter(s -> s.getName().equals(name)).findFirst().orElseThrow();
    }

    private static String attr(SpanData s, String key) {
        return s.getAttributes().get(AttributeKey.stringKey(key));
    }

    @Test
    void turnRetrievalAndGeneration_formOneTrace_withPseudonymousSessionAndMaskedContent() {
        when(pricing.estimate(eq("claude-sonnet-5"), anyInt(), anyInt())).thenReturn(new CostEstimate(
            new BigDecimal("0.003000"), new BigDecimal("0.001500"), new BigDecimal("0.004500"),
            "claude-sonnet-5", false));
        LangfuseObservability obs = observability(ContentMasker.Mode.MASKED);

        try (ObservedSpan turn = obs.startTrace("public-profile-chat", TraceInfo.of("PROFILE", "public-chat"))) {
            turn.input("Visitor A here, reach me at alpha@example.test");
            obs.current().session(TOKEN).tenant(1L).traceMetadata("turn_index", 3);
            try (ObservedSpan retrieval = obs.startObservation("rag.retrieve", ObservationType.RETRIEVER)) {
                retrieval.metadata("resolved_path", "HYBRID_GRAPH");
                try (ObservedSpan gen = obs.startGeneration("llm.rag_hyde", info("RAG_HYDE"))) {
                    gen.usage(1_000, 100, 1_100).output("hypothetical doc");
                }
            }
            try (ObservedSpan gen = obs.startGeneration("llm.profile_chat", info("PROFILE_CHAT"))) {
                gen.input(List.of(Map.of("role", "user", "content", "q"))).usage(1_000, 100, 1_100);
            }
        }

        assertThat(exporter.getFinishedSpanItems()).hasSize(4);
        SpanData turn = span("public-profile-chat");
        SpanData retrieval = span("rag.retrieve");
        SpanData hyde = span("llm.rag_hyde");
        SpanData answer = span("llm.profile_chat");

        // one trace, correct nesting
        assertThat(List.of(retrieval, hyde, answer)).allMatch(s -> s.getTraceId().equals(turn.getTraceId()));
        assertThat(retrieval.getParentSpanId()).isEqualTo(turn.getSpanId());
        assertThat(hyde.getParentSpanId()).isEqualTo(retrieval.getSpanId());
        assertThat(answer.getParentSpanId()).isEqualTo(turn.getSpanId());

        // trace attributes: name, env, release, pseudonymous session/tenant
        assertThat(attr(turn, "langfuse.trace.name")).isEqualTo("public-profile-chat");
        assertThat(attr(turn, "langfuse.environment")).isEqualTo("test");
        assertThat(attr(turn, "langfuse.release")).isEqualTo("9.9.9");
        assertThat(attr(turn, "langfuse.session.id")).startsWith("cs-").doesNotContain("0f4b3c2a");
        assertThat(attr(turn, "langfuse.trace.metadata.tenant")).startsWith("t-");
        assertThat(turn.getAttributes().get(AttributeKey.longKey("langfuse.trace.metadata.turn_index"))).isEqualTo(3L);
        assertThat(turn.getAttributes().get(AttributeKey.stringArrayKey("langfuse.trace.tags"))).containsExactly("public-chat");

        // masking before export
        assertThat(attr(turn, "langfuse.observation.input")).contains("<email>").doesNotContain("alpha@example.test");

        // observation types + generation mapping
        assertThat(attr(retrieval, "langfuse.observation.type")).isEqualTo("retriever");
        assertThat(attr(answer, "langfuse.observation.type")).isEqualTo("generation");
        assertThat(attr(answer, "langfuse.observation.model.name")).isEqualTo("claude-sonnet-5");
        assertThat(attr(answer, "gen_ai.request.model")).isEqualTo("claude-sonnet-5");
        assertThat(attr(answer, "langfuse.observation.usage_details"))
            .isEqualTo("{\"input\":1000,\"output\":100,\"total\":1100}");
        assertThat(attr(answer, "langfuse.observation.cost_details"))
            .isEqualTo("{\"input\":0.003,\"output\":0.0015,\"total\":0.0045}");
        assertThat(attr(answer, "langfuse.observation.metadata.cost_basis")).isEqualTo("list-price-estimate");
        assertThat(attr(answer, "langfuse.observation.model.parameters")).contains("max_tokens");
    }

    @Test
    void captureNone_exportsNoContentAtAll() {
        LangfuseObservability obs = observability(ContentMasker.Mode.NONE);

        try (ObservedSpan turn = obs.startTrace("t", TraceInfo.of("PROFILE"))) {
            turn.input("question").output("answer");
        }

        SpanData turn = span("t");
        assertThat(attr(turn, "langfuse.observation.input")).isNull();
        assertThat(attr(turn, "langfuse.observation.output")).isNull();
    }

    @Test
    void generationWithoutATrace_isItsOwnRoot_withPseudonymousUser() {
        when(pricing.estimate(eq("claude-sonnet-5"), anyInt(), anyInt())).thenReturn(CostEstimate.unpriced("claude-sonnet-5"));
        LangfuseObservability obs = observability(ContentMasker.Mode.MASKED);

        try (ObservedSpan gen = obs.startGeneration("llm.salary_suggestion", info("SALARY_SUGGESTION"))) {
            gen.usage(10, 5, 15);
        }

        SpanData gen = span("llm.salary_suggestion");
        assertThat(gen.getParentSpanContext().isValid()).isFalse();
        assertThat(attr(gen, "langfuse.trace.name")).isEqualTo("llm.salary_suggestion");
        assertThat(attr(gen, "langfuse.user.id")).startsWith("u-");
        assertThat(attr(gen, "langfuse.observation.cost_details")).isNull();
        assertThat(attr(gen, "langfuse.observation.metadata.cost_basis")).isEqualTo("unpriced");
    }

    @Test
    void failoverEvent_andErrorLevel_areMappedToLangfuseLevels() {
        LangfuseObservability obs = observability(ContentMasker.Mode.MASKED);

        try (ObservedSpan turn = obs.startTrace("t", TraceInfo.of("PROFILE"))) {
            try (ObservedSpan gen = obs.startGeneration("llm.profile_chat", info("PROFILE_CHAT"))) {
                gen.error(new IllegalStateException("upstream 500 for alpha@example.test"));
            }
            obs.event("llm.failover", ObservationLevel.WARNING, "codex failed (SERVER), trying openai",
                Map.of("from_provider", "codex", "attempt", 1));
        }

        SpanData failed = span("llm.profile_chat");
        assertThat(attr(failed, "langfuse.observation.level")).isEqualTo("ERROR");
        assertThat(attr(failed, "langfuse.observation.status_message"))
            .startsWith("IllegalStateException").contains("<email>");

        SpanData event = span("llm.failover");
        assertThat(attr(event, "langfuse.observation.type")).isEqualTo("event");
        assertThat(attr(event, "langfuse.observation.level")).isEqualTo("WARNING");
        assertThat(attr(event, "langfuse.observation.metadata.from_provider")).isEqualTo("codex");
        assertThat(event.getParentSpanId()).isEqualTo(span("t").getSpanId());
    }

    @Test
    void resumeOnAnotherThread_joinsTheOriginalTrace_andScoresTargetIt() throws Exception {
        LangfuseObservability obs = observability(ContentMasker.Mode.MASKED);
        TraceRef ref;
        try (ObservedSpan turn = obs.startTrace("t", TraceInfo.of("PROFILE"))) {
            ref = turn.traceRef();
        }
        assertThat(ref.isPresent()).isTrue();

        AtomicReference<String> evalTrace = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try (ObservedSpan eval = obs.resume(ref, "rag.evaluate", ObservationType.EVALUATOR)) {
                eval.output(Map.of("faithfulness", 0.9));
            }
            obs.score(ref, "ragas.faithfulness", 0.9, "judge=claude-sonnet-5");
        });
        worker.start();
        worker.join();

        SpanData eval = span("rag.evaluate");
        assertThat(eval.getTraceId()).isEqualTo(ref.traceId());
        assertThat(eval.getParentSpanId()).isEqualTo(ref.observationId());
        assertThat(attr(eval, "langfuse.observation.type")).isEqualTo("evaluator");
        verify(api).createScore(eq(ref.traceId()), eq(ref.observationId()), eq("ragas.faithfulness"),
            eq(0.9), eq("judge=claude-sonnet-5"), eq("test"));
    }

    @Test
    void noneRefIsIgnored() {
        LangfuseObservability obs = observability(ContentMasker.Mode.MASKED);
        assertThat(obs.resume(TraceRef.NONE, "x", ObservationType.EVALUATOR)).isSameAs(ObservedSpan.NOOP);
        obs.score(TraceRef.NONE, "x", 1.0, null);
        verify(api, org.mockito.Mockito.never()).createScore(isNull(), isNull(), eq("x"), eq(1.0), isNull(), eq("test"));
        assertThat(exporter.getFinishedSpanItems()).isEmpty();
    }

    private static GenerationInfo info(String kind) {
        return new GenerationInfo(kind, "openai", "claude-sonnet-5", "PLATFORM_PROXY", 1L, 7L, 1, 800, 0.3);
    }
}
