package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;

/**
 * Persists one row in {@code llm_usage_event} per successful LLM completion.
 *
 * <p>Lives in its own bean so the {@link Transactional#propagation()} =
 * {@link Propagation#REQUIRES_NEW} actually takes effect: when the caller
 * (e.g. a controller endpoint annotated {@code @Transactional(readOnly=true)})
 * hands work down to {@link LlmRouterService}, persisting the usage event
 * inside the same tx forces the INSERT through a read-only Postgres
 * connection and bombs with SQLState 25006. By suspending the caller's
 * tx and opening a fresh writeable one, the INSERT lands cleanly.
 *
 * <p>Telemetry must NEVER fail the request that produced it, so the
 * method also declares {@code noRollbackFor = Throwable.class}, the
 * inner save is wrapped in a defensive try/catch, and any exception is
 * swallowed to a WARN log.
 *
 * <p><b>impl/langfuse — the ledger is back to being a ledger.</b> On main this service
 * also wrote a list-price cost snapshot and the conversation coordinates (chat session,
 * session kind, turn index, prompt hash; Spec 049/050) onto every row, so the admin
 * telemetry dashboard could answer "what did this interview cost". Those questions now
 * belong to Langfuse (generation cost_details, sessions, trace metadata), fed by
 * {@code LlmRouterService} through {@code LlmObservability}. What stays here is what the
 * product <em>enforces</em> at runtime and must therefore be local, transactional and
 * independent of any external service: tokens per tenant / user / source / kind, read by
 * the BYOK monthly budget ({@code ByokAwareLlmRouter}), {@code /api/me/usage} and the
 * admin usage page. The cost/scope columns stay in the schema (no destructive migration
 * on this branch) and are left at their DB defaults.
 *
 * <p>It still emits the live Micrometer meters named per the OpenTelemetry GenAI semantic
 * conventions ({@code gen_ai.*}): free, local, scrapeable from actuator even with Langfuse
 * off. The cost meter moved to Langfuse with the rest of the cost analytics.
 */
@Service
@Slf4j
public class LlmUsageTrackingService {

    /** OTel GenAI semconv: token consumption counter. */
    private static final String METER_TOKENS = "gen_ai.client.token.usage";
    /** OTel GenAI semconv: end-to-end call duration. */
    private static final String METER_DURATION = "gen_ai.client.operation.duration";

    private final LlmUsageEventRepository repository;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    /**
     * {@code MeterRegistry} arrives via {@link ObjectProvider} so this module still
     * starts in contexts without actuator (plain unit tests, slices).
     */
    public LlmUsageTrackingService(LlmUsageEventRepository repository,
                                   ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.repository = repository;
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = Throwable.class)
    public void track(Long tenantId, Long userId, LlmSource source,
                      String provider, String model, String requestKind,
                      LlmResponse response, long latencyMs) {
        if (tenantId == null) {
            log.debug("usage_event skip — null tenantId provider={} kind={}", provider, requestKind);
            return;
        }
        try {
            LlmUsageEvent event = new LlmUsageEvent();
            event.setTenantId(tenantId);
            event.setUserId(userId);
            event.setSource(source.name());
            event.setProvider(provider);
            event.setModel(model);
            event.setRequestKind(requestKind);
            event.setInputTokens(response.inputTokens());
            event.setOutputTokens(response.outputTokens());
            event.setTotalTokens(response.totalTokens());
            event.setLatencyMs((int) Math.min(Integer.MAX_VALUE, latencyMs));
            event.setCreatedAt(OffsetDateTime.now());

            recordMeters(event, provider, model, requestKind, latencyMs);

            repository.save(event);
        } catch (Exception ex) {
            log.warn("usage_event persist failed tenantId={} userId={} kind={} err={}",
                tenantId, userId, requestKind, ex.toString());
        }
    }

    /**
     * Emits the live meters. Tag values are OTel GenAI semconv attribute names so
     * the series can be shipped to any OTel-compatible backend without renaming.
     */
    private void recordMeters(LlmUsageEvent event, String provider, String model,
                              String requestKind, long latencyMs) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        Tags base = Tags.of(
            "gen_ai.system", safeTag(provider),
            "gen_ai.request.model", safeTag(model),
            "gen_ai.operation.name", safeTag(requestKind));

        registry.counter(METER_TOKENS, base.and("gen_ai.token.type", "input"))
            .increment(event.getInputTokens());
        registry.counter(METER_TOKENS, base.and("gen_ai.token.type", "output"))
            .increment(event.getOutputTokens());
        registry.timer(METER_DURATION, base).record(latencyMs, TimeUnit.MILLISECONDS);
    }

    /** Micrometer rejects null tag values and unbounded cardinality hurts; keep it tame. */
    private static String safeTag(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value;
    }
}
