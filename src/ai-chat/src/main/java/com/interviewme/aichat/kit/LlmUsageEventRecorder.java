package com.interviewme.aichat.kit;

import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorder;
import io.github.fhgomes.fhgkit.llm.CostEstimate;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * The one {@link AiUsageRecorder} in the application: turns a kit
 * {@link AiUsageEvent} into the {@code llm_usage_event} row that Spec 043/049/050
 * have written, column for column (fhg-kit alignment, wave 1).
 *
 * <h2>Mapping — unchanged in the table</h2>
 * <table border="1">
 *   <caption>event → {@code llm_usage_event}</caption>
 *   <tr><th>event</th><th>column</th><th>note</th></tr>
 *   <tr><td>{@code tenantId}</td><td>{@code tenant_id}</td><td>parsed as Long; required</td></tr>
 *   <tr><td>{@code userId}</td><td>{@code user_id}</td><td>parsed as Long, null-safe</td></tr>
 *   <tr><td>{@code attributes[source]}</td><td>{@code source}</td><td>{@code LlmSource.name()}</td></tr>
 *   <tr><td>{@code model.provider()} / {@code model.modelId()}</td><td>{@code provider} / {@code model}</td><td>verbatim</td></tr>
 *   <tr><td>{@code purpose}</td><td>{@code request_kind}</td><td>verbatim</td></tr>
 *   <tr><td>{@code tokens.input()} / {@code tokens.output()}</td><td>{@code input_tokens} / {@code output_tokens}</td><td>verbatim</td></tr>
 *   <tr><td>{@code attributes[totalTokens]}, else {@code tokens.total()}</td><td>{@code total_tokens}</td>
 *       <td>the provider-reported total is preserved verbatim (prompt-cache attribution
 *       may already be folded into the input count, see {@code LlmRouterService})</td></tr>
 *   <tr><td>{@code latency}</td><td>{@code latency_ms}</td><td>whole ms, clamped to int</td></tr>
 *   <tr><td>{@code correlationId}</td><td>{@code chat_session_id}</td><td>Long when numeric, else null</td></tr>
 *   <tr><td>{@code attributes[sessionKind|turnIndex|promptHash]}</td><td>same-named columns</td><td>absent = NULL (non-conversational calls)</td></tr>
 *   <tr><td>{@code cost}</td><td>{@code est_*_cost}, {@code pricing_model}, {@code priced}</td>
 *       <td>{@code ESTIMATED} → amounts + {@code pricedAs} + {@code true}; anything else
 *       (null, {@code UNKNOWN_MODEL}, {@code UNKNOWN_TOKENS}) → zeros (never NULL, so
 *       {@code SUM()} never COALESCEs), {@code pricedAs} or the model id, {@code false}</td></tr>
 *   <tr><td>{@code occurredAt}</td><td>{@code created_at}</td><td>same instant, system zone</td></tr>
 * </table>
 * <p>{@code outcome}, {@code errorType} and the event {@code id} have no column: this
 * ledger is success-only (the caller only records {@code OK} events) and failure rows
 * are a schema change for a later wave. The event never carries prompt or completion
 * text and the entity has no column that could hold it.
 *
 * <h2>Where the transaction and the swallow live</h2>
 * <p>{@link #record} runs {@code REQUIRES_NEW} — the same boundary
 * {@code LlmUsageTrackingService.track} used to declare: when the caller is a
 * {@code @Transactional(readOnly = true)} controller path, inserting inside its tx
 * forces the INSERT through a read-only Postgres connection (SQLState 25006).
 * A failure propagates OUT of this method on purpose: the tracking service wraps
 * this recorder in {@code AiUsageRecorders.safe}, which is the boundary that logs
 * and drops the event. Telemetry must never fail the request that produced it.
 *
 * <p>It also emits the live Micrometer meters named per the OpenTelemetry GenAI
 * semantic conventions ({@code gen_ai.*}), exactly as before.
 */
@Component
@Slf4j
public class LlmUsageEventRecorder implements AiUsageRecorder {

    /** Attribute keys the tracking service puts on the event; the adapter reads them back. */
    public static final String ATTR_SOURCE = "source";
    public static final String ATTR_SESSION_KIND = "sessionKind";
    public static final String ATTR_TURN_INDEX = "turnIndex";
    public static final String ATTR_PROMPT_HASH = "promptHash";
    public static final String ATTR_TOTAL_TOKENS = "totalTokens";

    /** OTel GenAI semconv: token consumption counter. */
    static final String METER_TOKENS = "gen_ai.client.token.usage";
    /** OTel GenAI semconv: end-to-end call duration. */
    static final String METER_DURATION = "gen_ai.client.operation.duration";
    /** Local extension (not in semconv): estimated spend at list prices. */
    static final String METER_COST = "gen_ai.client.cost.usd";

    private final LlmUsageEventRepository repository;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    /**
     * {@code MeterRegistry} arrives via {@link ObjectProvider} so this module still
     * starts in contexts without actuator (plain unit tests, slices).
     */
    public LlmUsageEventRecorder(LlmUsageEventRepository repository,
                                 ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.repository = repository;
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = Throwable.class)
    public void record(AiUsageEvent event) {
        LlmUsageEvent row = toRow(event);
        recordMeters(row, event);
        repository.save(row);
    }

    /** Pure mapping, package-visible so the 1:1 claim is testable without a repository. */
    static LlmUsageEvent toRow(AiUsageEvent event) {
        Map<String, String> attributes = event.attributes();
        LlmUsageEvent row = new LlmUsageEvent();
        row.setTenantId(Long.valueOf(require(event.tenantId(), "tenantId")));
        row.setUserId(parseLong(event.userId()));
        row.setSource(attributes.get(ATTR_SOURCE));
        row.setProvider(event.model().provider());
        row.setModel(event.model().modelId());
        row.setRequestKind(event.purpose());
        row.setInputTokens(event.tokens().input());
        row.setOutputTokens(event.tokens().output());
        Integer total = parseInt(attributes.get(ATTR_TOTAL_TOKENS));
        row.setTotalTokens(total != null ? total : event.tokens().total());
        row.setLatencyMs((int) Math.min(Integer.MAX_VALUE, event.latency().toMillis()));
        row.setCreatedAt(OffsetDateTime.ofInstant(event.occurredAt(), ZoneId.systemDefault()));

        row.setChatSessionId(parseLong(event.correlationId()));
        row.setSessionKind(attributes.get(ATTR_SESSION_KIND));
        row.setTurnIndex(parseInt(attributes.get(ATTR_TURN_INDEX)));
        row.setPromptHash(attributes.get(ATTR_PROMPT_HASH));

        applyCost(row, event);
        return row;
    }

    /**
     * Spec 049 — an unpriced model (no entry in {@code ai.pricing}) leaves the cost
     * columns at zero and flags {@code priced=false} so the dashboard can warn that
     * totals understate reality rather than silently reporting a too-low number.
     */
    private static void applyCost(LlmUsageEvent row, AiUsageEvent event) {
        CostEstimate cost = event.cost();
        String modelId = event.model().modelId();
        if (cost == null || !cost.isKnown()) {
            row.setEstInputCost(BigDecimal.ZERO);
            row.setEstOutputCost(BigDecimal.ZERO);
            row.setEstTotalCost(BigDecimal.ZERO);
            row.setPricingModel(cost != null && cost.pricedAs() != null ? cost.pricedAs() : modelId);
            row.setPriced(false);
            return;
        }
        row.setEstInputCost(nonNull(cost.input()));
        row.setEstOutputCost(nonNull(cost.output()));
        row.setEstTotalCost(nonNull(cost.total()));
        row.setPricingModel(cost.pricedAs() != null ? cost.pricedAs() : modelId);
        row.setPriced(true);
    }

    /**
     * Emits the live meters. Tag values are OTel GenAI semconv attribute names so
     * the series can be shipped to any OTel-compatible backend later without
     * renaming anything.
     */
    private void recordMeters(LlmUsageEvent row, AiUsageEvent event) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry == null) {
            return;
        }
        String provider = safeTag(event.model().provider());
        String model = safeTag(event.model().modelId());
        Tags base = Tags.of(
            "gen_ai.system", provider,
            "gen_ai.request.model", model,
            "gen_ai.operation.name", safeTag(event.purpose()));

        registry.counter(METER_TOKENS, base.and("gen_ai.token.type", "input"))
            .increment(row.getInputTokens());
        registry.counter(METER_TOKENS, base.and("gen_ai.token.type", "output"))
            .increment(row.getOutputTokens());
        registry.timer(METER_DURATION, base).record(event.latency().toMillis(), TimeUnit.MILLISECONDS);
        registry.counter(METER_COST, Tags.of("gen_ai.system", provider, "gen_ai.request.model", model))
            .increment(row.getEstTotalCost().doubleValue());
    }

    /** Micrometer rejects null tag values and unbounded cardinality hurts; keep it tame. */
    private static String safeTag(String value) {
        return (value == null || value.isBlank()) ? LlmModelRefs.UNKNOWN : value;
    }

    private static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required on a usage event");
        }
        return value.trim();
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseInt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal nonNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
