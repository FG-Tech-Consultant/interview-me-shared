package com.interviewme.aichat.ledger;

import io.github.fhgomes.fhgkit.llm.AiCallOutcome;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.CostEstimate;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportEventIds;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportRowMapper;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code llm_usage_event} row to the kit's content-free {@link AiUsageEvent} (spec 056).
 *
 * <table border="1">
 *   <caption>row to event</caption>
 *   <tr><th>row</th><th>event</th><th>note</th></tr>
 *   <tr><td>{@code id}</td><td>{@code id}</td><td>{@code ExportEventIds.stable("interviewme","llm_usage_event",id)}</td></tr>
 *   <tr><td>{@code created_at}</td><td>{@code occurredAt}</td><td>same instant</td></tr>
 *   <tr><td>{@code provider}, {@code model}</td><td>{@code model}</td><td>verbatim</td></tr>
 *   <tr><td>{@code request_kind}</td><td>{@code purpose}</td><td>upper-case, at most 64, blank = {@code UNKNOWN}</td></tr>
 *   <tr><td>(none)</td><td>{@code outcome}</td><td>always {@code OK}: the table is success-only (no failure column)</td></tr>
 *   <tr><td>{@code input_tokens}, {@code output_tokens}</td><td>{@code tokens}</td><td>exact; cache split 0/0 (no column)</td></tr>
 *   <tr><td>{@code latency_ms}</td><td>{@code latency}</td><td>null = 0</td></tr>
 *   <tr><td>{@code tenant_id}, {@code user_id}</td><td>{@code tenantId}, {@code userId}</td><td>opaque strings</td></tr>
 *   <tr><td>{@code source}, {@code session_kind}, {@code turn_index}, {@code pricing_model}</td><td>attributes</td>
 *       <td>only these four, only when present</td></tr>
 *   <tr><td>{@code est_*_cost}</td><td>{@code cost}</td><td>{@code ESTIMATED} USD when {@code priced}, else null</td></tr>
 * </table>
 * Never mapped: {@code prompt_hash}, {@code chat_session_id} (the row type does not even carry them).
 */
public final class LlmUsageEventLedgerMapper implements ExportRowMapper<LlmUsageExportRow> {

    public static final String APP = "interviewme";
    public static final String ROW_KIND = "llm_usage_event";
    static final String UNKNOWN_PURPOSE = "UNKNOWN";
    static final int MAX_PURPOSE = 64;

    /**
     * @throws IllegalArgumentException when a part is invalid for the kit (for example a negative amount); the kit
     *                                  exporter counts the row as skipped and moves on
     */
    @Override
    public Optional<AiUsageEvent> map(LlmUsageExportRow row) {
        AiUsageEvent.Builder event = AiUsageEvent.builder()
                .id(ExportEventIds.stable(APP, ROW_KIND, Long.toString(row.id())))
                .occurredAt(row.createdAt())
                .model(new ModelRef(row.provider(), row.model()))
                .purpose(purpose(row.requestKind()))
                .outcome(AiCallOutcome.OK)
                .tokens(TokenUsage.exact(Math.max(0, row.inputTokens()), Math.max(0, row.outputTokens())))
                .latency(Duration.ofMillis(row.latencyMs() == null ? 0 : Math.max(0, row.latencyMs())))
                .tenantId(Long.toString(row.tenantId()))
                .userId(row.userId() == null ? null : Long.toString(row.userId()))
                .cost(cost(row));
        attribute(event, "source", row.source());
        attribute(event, "sessionKind", row.sessionKind());
        attribute(event, "turnIndex", row.turnIndex() == null ? null : Integer.toString(row.turnIndex()));
        attribute(event, "pricingModel", row.pricingModel());
        return Optional.of(event.build());
    }

    static String purpose(String requestKind) {
        if (requestKind == null || requestKind.isBlank()) {
            return UNKNOWN_PURPOSE;
        }
        String upper = requestKind.trim().toUpperCase(Locale.ROOT);
        return upper.length() > MAX_PURPOSE ? upper.substring(0, MAX_PURPOSE) : upper;
    }

    /** The list-price snapshot when the model was priced; null otherwise (the ledger prices on its own table). */
    private static CostEstimate cost(LlmUsageExportRow row) {
        if (!row.priced() || row.estTotalCost() == null) {
            return null;
        }
        return new CostEstimate(CostEstimate.Status.ESTIMATED, "USD",
                row.estInputCost() == null ? java.math.BigDecimal.ZERO : row.estInputCost(),
                row.estOutputCost() == null ? java.math.BigDecimal.ZERO : row.estOutputCost(),
                row.estTotalCost(), blankToNull(row.pricingModel()));
    }

    private static void attribute(AiUsageEvent.Builder event, String key, String value) {
        String clean = blankToNull(value);
        if (clean != null) {
            event.attribute(key, clean);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
