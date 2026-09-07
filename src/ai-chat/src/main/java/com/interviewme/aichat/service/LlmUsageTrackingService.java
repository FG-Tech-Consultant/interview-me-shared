package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.telemetry.LlmUsageContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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
 * <p>Spec 049 adds two enrichments inside that same swallow-and-warn boundary:
 * <ul>
 *   <li><b>Cost snapshot</b> — {@link LlmPricingService} prices the call at
 *       configured list prices and the result is written onto the row. Snapshotting
 *       (rather than joining a live price table at read time) keeps historical
 *       audits stable when list prices change.</li>
 *   <li><b>Conversation coordinates</b> — {@link LlmUsageContext} supplies the
 *       chat session, session kind and turn index of the enclosing chat turn, which
 *       is what makes per-interview and per-question analytics possible.</li>
 * </ul>
 *
 * <p>It also emits live Micrometer meters named per the OpenTelemetry GenAI
 * semantic conventions ({@code gen_ai.*}), so the same numbers are scrapeable
 * from actuator without any new infrastructure.
 */
@Service
@Slf4j
public class LlmUsageTrackingService {

    /** OTel GenAI semconv: token consumption counter. */
    private static final String METER_TOKENS = "gen_ai.client.token.usage";
    /** OTel GenAI semconv: end-to-end call duration. */
    private static final String METER_DURATION = "gen_ai.client.operation.duration";
    /** Local extension (not in semconv): estimated spend at list prices. */
    private static final String METER_COST = "gen_ai.client.cost.usd";

    private final LlmUsageEventRepository repository;
    private final LlmPricingService pricingService;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    /**
     * {@code MeterRegistry} arrives via {@link ObjectProvider} so this module still
     * starts in contexts without actuator (plain unit tests, slices).
     */
    public LlmUsageTrackingService(LlmUsageEventRepository repository,
                                   LlmPricingService pricingService,
                                   ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.repository = repository;
        this.pricingService = pricingService;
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

            applyCostSnapshot(event, model, response);
            applyConversationScope(event);

            recordMeters(event, provider, model, requestKind, latencyMs);

            repository.save(event);
        } catch (Exception ex) {
            log.warn("usage_event persist failed tenantId={} userId={} kind={} err={}",
                tenantId, userId, requestKind, ex.toString());
        }
    }

    /**
     * Spec 049 — prices the call and writes the estimate onto the row. An unpriced
     * model (no entry in {@code interviewme.ai.pricing}) leaves the cost columns at
     * zero and flags {@code priced=false} so the dashboard can warn that totals
     * understate reality rather than silently reporting a too-low number.
     */
    private void applyCostSnapshot(LlmUsageEvent event, String model, LlmResponse response) {
        CostEstimate estimate = pricingService.estimate(
            model, response.inputTokens(), response.outputTokens());
        if (estimate == null || estimate.unpriced()) {
            event.setEstInputCost(BigDecimal.ZERO);
            event.setEstOutputCost(BigDecimal.ZERO);
            event.setEstTotalCost(BigDecimal.ZERO);
            event.setPricingModel(estimate != null ? estimate.pricingModel() : model);
            event.setPriced(false);
            return;
        }
        event.setEstInputCost(nonNull(estimate.inputUsd()));
        event.setEstOutputCost(nonNull(estimate.outputUsd()));
        event.setEstTotalCost(nonNull(estimate.totalUsd()));
        event.setPricingModel(estimate.pricingModel());
        event.setPriced(true);
    }

    /**
     * Spec 049 — stamps the enclosing chat turn's coordinates. Null scope is the
     * normal case for non-conversational kinds (job description generation, salary
     * suggestion, LinkedIn draft), which simply leave the columns NULL.
     */
    private void applyConversationScope(LlmUsageEvent event) {
        LlmUsageContext.Scope scope = LlmUsageContext.current();
        if (scope == null) {
            return;
        }
        event.setChatSessionId(scope.chatSessionId());
        event.setSessionKind(scope.sessionKind());
        event.setTurnIndex(scope.turnIndex());
        // Spec 050 — null when the call has no versioned template (HyDE, rerank).
        event.setPromptHash(scope.promptHash());
    }

    /**
     * Emits the live meters. Tag values are OTel GenAI semconv attribute names so
     * the series can be shipped to any OTel-compatible backend later without
     * renaming anything.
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
        registry.counter(METER_COST,
                Tags.of("gen_ai.system", safeTag(provider), "gen_ai.request.model", safeTag(model)))
            .increment(event.getEstTotalCost().doubleValue());
    }

    /** Micrometer rejects null tag values and unbounded cardinality hurts; keep it tame. */
    private static String safeTag(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value;
    }

    private static BigDecimal nonNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
