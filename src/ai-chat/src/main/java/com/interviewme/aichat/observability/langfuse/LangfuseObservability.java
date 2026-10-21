package com.interviewme.aichat.observability.langfuse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.observability.ContentMasker;
import com.interviewme.aichat.observability.GenerationInfo;
import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.ObservationLevel;
import com.interviewme.aichat.observability.ObservationType;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.observability.Pseudonymizer;
import com.interviewme.aichat.observability.TraceInfo;
import com.interviewme.aichat.observability.TraceRef;
import com.interviewme.aichat.service.LlmPricingService;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.interviewme.aichat.observability.langfuse.LangfuseAttributes.*;

/**
 * Langfuse implementation of {@link LlmObservability} on top of a dedicated OpenTelemetry
 * {@link Tracer} (see {@link LangfuseConfiguration}). Spans are exported by the OTel
 * {@code BatchSpanProcessor} on its own thread, so nothing here does network I/O on the
 * request path — except {@link #score}, which only the async evaluation worker calls.
 *
 * <p>Why OTel and not the {@code langfuse-java} client: since Langfuse v4 the OTLP endpoint
 * is the only trace ingestion path ({@code langfuse-java} 0.3.0 is a generated REST client
 * for prompts/datasets/scores and explicitly does not ingest traces). Emitting OTel spans also
 * keeps the instrumentation vendor-neutral: point the exporter elsewhere and the
 * {@code gen_ai.*} attributes still mean the same thing.
 *
 * <p>Every method swallows its own failures: observability must never break a chat turn.
 */
@Slf4j
public class LangfuseObservability implements LlmObservability {

    private static final AttributeKey<List<String>> TAGS_KEY = AttributeKey.stringArrayKey(TRACE_TAGS);

    private final Tracer tracer;
    private final LangfuseProperties props;
    private final ContentMasker masker;
    private final Pseudonymizer pseudonymizer;
    private final LlmPricingService pricingService;
    private final LangfuseApiClient api;
    private final ObjectMapper json = new ObjectMapper();

    public LangfuseObservability(Tracer tracer, LangfuseProperties props, ContentMasker masker,
                                 Pseudonymizer pseudonymizer, LlmPricingService pricingService,
                                 LangfuseApiClient api) {
        this.tracer = tracer;
        this.props = props;
        this.masker = masker;
        this.pseudonymizer = pseudonymizer;
        this.pricingService = pricingService;
        this.api = api;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public ObservedSpan startTrace(String name, TraceInfo info) {
        try {
            Span span = tracer.spanBuilder(name).setNoParent().startSpan();
            stampRoot(span, name);
            if (info != null) {
                if (info.sessionKind() != null) {
                    span.setAttribute(TRACE_METADATA + "session_kind", info.sessionKind());
                }
                if (info.tags() != null && !info.tags().isEmpty()) {
                    span.setAttribute(TAGS_KEY, info.tags());
                }
            }
            return new OtelSpan(span, ObservationType.SPAN, true);
        } catch (RuntimeException e) {
            log.debug("langfuse startTrace failed: {}", e.toString());
            return ObservedSpan.NOOP;
        }
    }

    @Override
    public ObservedSpan current() {
        Span span = Span.current();
        return span.getSpanContext().isValid() ? new OtelSpan(span, null, false) : ObservedSpan.NOOP;
    }

    @Override
    public ObservedSpan startObservation(String name, ObservationType type) {
        try {
            Span span = tracer.spanBuilder(name).startSpan();
            if (!Span.current().getSpanContext().isValid()) {
                stampRoot(span, name);
            }
            return new OtelSpan(span, type, true);
        } catch (RuntimeException e) {
            log.debug("langfuse startObservation failed: {}", e.toString());
            return ObservedSpan.NOOP;
        }
    }

    @Override
    public ObservedSpan startGeneration(String name, GenerationInfo info) {
        try {
            boolean root = !Span.current().getSpanContext().isValid();
            Span span = tracer.spanBuilder(name).startSpan();
            OtelSpan gen = new OtelSpan(span, ObservationType.GENERATION, true);
            if (root) {
                // Non-conversational call (job description, salary, LinkedIn draft…):
                // the generation is the whole trace, so it carries the trace attributes.
                stampRoot(span, name);
                gen.tenant(info.tenantId());
                gen.subject("user", info.userId());
            }
            gen.model(info.model());
            span.setAttribute(GEN_AI_SYSTEM, safe(info.provider()));
            span.setAttribute(GEN_AI_OPERATION, "chat");
            gen.metadata("provider", info.provider());
            gen.metadata("source", info.source());
            gen.metadata("request_kind", info.requestKind());
            gen.metadata("attempt", info.attempt());
            Map<String, Object> params = new LinkedHashMap<>();
            if (info.maxTokens() != null) params.put("max_tokens", info.maxTokens());
            if (info.temperature() != null) params.put("temperature", info.temperature());
            if (!params.isEmpty()) {
                // The claude-proxy ignores both; recorded as *requested*, not as applied.
                span.setAttribute(MODEL_PARAMETERS, toJson(params));
            }
            return gen;
        } catch (RuntimeException e) {
            log.debug("langfuse startGeneration failed: {}", e.toString());
            return ObservedSpan.NOOP;
        }
    }

    @Override
    public void event(String name, ObservationLevel level, String message, Map<String, ?> metadata) {
        try (ObservedSpan ev = startObservation(name, ObservationType.EVENT)) {
            ev.level(level, message);
            if (metadata != null) {
                metadata.forEach(ev::metadata);
            }
        } catch (RuntimeException e) {
            log.debug("langfuse event failed: {}", e.toString());
        }
    }

    @Override
    public ObservedSpan resume(TraceRef ref, String name, ObservationType type) {
        if (ref == null || !ref.isPresent()) {
            return ObservedSpan.NOOP;
        }
        try {
            SpanContext remote = SpanContext.createFromRemoteParent(
                ref.traceId(), ref.observationId(), TraceFlags.getSampled(), TraceState.getDefault());
            Span span = tracer.spanBuilder(name)
                .setParent(Context.root().with(Span.wrap(remote)))
                .startSpan();
            return new OtelSpan(span, type, true);
        } catch (RuntimeException e) {
            log.debug("langfuse resume failed: {}", e.toString());
            return ObservedSpan.NOOP;
        }
    }

    @Override
    public void score(TraceRef ref, String name, double value, String comment) {
        if (ref == null || !ref.isPresent()) {
            return;
        }
        api.createScore(ref.traceId(), ref.observationId(), name, value, ContentMasker.mask(comment),
            props.getEnvironment());
    }

    // ------------------------------------------------------------------ helpers

    private void stampRoot(Span span, String name) {
        span.setAttribute(TRACE_NAME, name);
        if (props.getEnvironment() != null) {
            span.setAttribute(ENVIRONMENT, props.getEnvironment());
        }
        if (props.getRelease() != null && !props.getRelease().isBlank()) {
            span.setAttribute(RELEASE, props.getRelease());
        }
    }

    private String toJson(Object value) {
        if (value instanceof String s) {
            return s;
        }
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static String safe(String v) {
        return v == null || v.isBlank() ? "unknown" : v;
    }

    /** One open OTel span, current on the creating thread until {@link #close()}. */
    private final class OtelSpan implements ObservedSpan {

        private final Span span;
        private final Scope scope;
        private final AtomicBoolean closed = new AtomicBoolean();
        private String model;

        /** {@code owning=false}: a view on an already-current span; never ends it. */
        OtelSpan(Span span, ObservationType type, boolean owning) {
            this.span = span;
            if (type != null) {
                span.setAttribute(OBS_TYPE, type.wire());
            }
            this.scope = owning ? span.makeCurrent() : null;
            if (!owning) {
                closed.set(true);
            }
        }

        ObservedSpan model(String model) {
            this.model = model;
            if (model != null) {
                span.setAttribute(MODEL, model);
                span.setAttribute(GEN_AI_REQUEST_MODEL, model);
            }
            return this;
        }

        @Override
        public ObservedSpan input(Object value) {
            return content(OBS_INPUT, value);
        }

        @Override
        public ObservedSpan output(Object value) {
            return content(OBS_OUTPUT, value);
        }

        private ObservedSpan content(String key, Object value) {
            try {
                if (value == null || masker.mode() == ContentMasker.Mode.NONE) {
                    return this;
                }
                String exported = masker.apply(toJson(value));
                if (exported != null) {
                    span.setAttribute(key, exported);
                }
            } catch (RuntimeException e) {
                log.debug("langfuse content attr failed: {}", e.toString());
            }
            return this;
        }

        @Override
        public ObservedSpan metadata(String key, Object value) {
            return attr(OBS_METADATA + key, value);
        }

        @Override
        public ObservedSpan traceMetadata(String key, Object value) {
            return attr(TRACE_METADATA + key, value);
        }

        private ObservedSpan attr(String key, Object value) {
            if (key == null || value == null) {
                return this;
            }
            try {
                if (value instanceof Number n && !(value instanceof BigDecimal)) {
                    if (n instanceof Double || n instanceof Float) {
                        span.setAttribute(key, n.doubleValue());
                    } else {
                        span.setAttribute(key, n.longValue());
                    }
                } else if (value instanceof Boolean b) {
                    span.setAttribute(key, b);
                } else {
                    span.setAttribute(key, toJson(value instanceof BigDecimal bd ? bd.toPlainString() : value));
                }
            } catch (RuntimeException e) {
                log.debug("langfuse attr failed key={}: {}", key, e.toString());
            }
            return this;
        }

        /**
         * Usage as measured by the app, plus an explicit cost. Explicit beats inferred in
         * Langfuse: the proxy model ids ({@code claude-sonnet-5}) would otherwise be priced by
         * whatever model definition happens to match, and the subscription's real marginal
         * cost is ~0 — so we send the same list-price ESTIMATE main writes to its ledger.
         */
        @Override
        public ObservedSpan usage(int inputTokens, int outputTokens, int totalTokens) {
            try {
                Map<String, Integer> usage = new LinkedHashMap<>();
                usage.put("input", inputTokens);
                usage.put("output", outputTokens);
                usage.put("total", totalTokens);
                span.setAttribute(USAGE, toJson(usage));
                span.setAttribute(GEN_AI_INPUT_TOKENS, (long) inputTokens);
                span.setAttribute(GEN_AI_OUTPUT_TOKENS, (long) outputTokens);

                CostEstimate cost = pricingService.estimate(model, inputTokens, outputTokens);
                if (cost != null && !cost.unpriced()) {
                    Map<String, Double> details = new LinkedHashMap<>();
                    details.put("input", cost.inputUsd().doubleValue());
                    details.put("output", cost.outputUsd().doubleValue());
                    details.put("total", cost.totalUsd().doubleValue());
                    span.setAttribute(COST, toJson(details));
                    metadata("cost_basis", "list-price-estimate");
                } else {
                    metadata("cost_basis", "unpriced");
                }
            } catch (RuntimeException e) {
                log.debug("langfuse usage attr failed: {}", e.toString());
            }
            return this;
        }

        @Override
        public ObservedSpan session(String rawSessionKey) {
            String pseudo = pseudonymizer.of("chat_session", rawSessionKey);
            if (pseudo != null) {
                span.setAttribute(SESSION_ID, pseudo);
            }
            return this;
        }

        @Override
        public ObservedSpan subject(String kind, Object rawId) {
            String pseudo = pseudonymizer.of(kind, rawId);
            if (pseudo != null) {
                span.setAttribute(USER_ID, pseudo);
            }
            return this;
        }

        @Override
        public ObservedSpan tenant(Long tenantId) {
            String pseudo = pseudonymizer.of("tenant", tenantId);
            if (pseudo != null) {
                span.setAttribute(TRACE_METADATA + "tenant", pseudo);
            }
            return this;
        }

        @Override
        public ObservedSpan level(ObservationLevel level, String statusMessage) {
            if (level == null) {
                return this;
            }
            span.setAttribute(OBS_LEVEL, level.name());
            if (statusMessage != null) {
                span.setAttribute(OBS_STATUS, ContentMasker.mask(statusMessage));
            }
            if (level == ObservationLevel.ERROR) {
                span.setStatus(StatusCode.ERROR, statusMessage == null ? "" : ContentMasker.mask(statusMessage));
            }
            return this;
        }

        @Override
        public ObservedSpan error(Throwable error) {
            if (error == null) {
                return this;
            }
            return level(ObservationLevel.ERROR, error.getClass().getSimpleName() + ": " + error.getMessage());
        }

        @Override
        public TraceRef traceRef() {
            SpanContext ctx = span.getSpanContext();
            // An unsampled span is never exported; a score against it would dangle.
            return ctx.isValid() && ctx.isSampled()
                ? new TraceRef(ctx.getTraceId(), ctx.getSpanId())
                : TraceRef.NONE;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                span.end();
            } finally {
                if (scope != null) scope.close();
            }
        }
    }
}
