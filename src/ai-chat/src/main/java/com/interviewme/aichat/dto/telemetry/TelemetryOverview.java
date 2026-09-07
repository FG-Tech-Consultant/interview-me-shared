package com.interviewme.aichat.dto.telemetry;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Spec 049 — the whole admin dashboard in one payload (US-1..US-6).
 *
 * <p>{@code scope} is the <b>effective</b> scope, echoed back so the UI can never
 * claim to be showing platform-wide data when the request was downgraded to tenant
 * scope for lack of authorisation.
 *
 * <p>Every cost figure is an estimate at configured list prices — production runs
 * through a subscription proxy whose marginal cost is ~0. The UI is required to
 * label it as such.
 */
public record TelemetryOverview(
    String scope,
    /** Whether the caller is allowed to switch to platform scope — drives the UI toggle. */
    boolean platformScopeAvailable,
    OffsetDateTime from,
    OffsetDateTime to,
    int days,

    TelemetryTotals totals,
    ConversationStats conversations,

    ConversationRow mostExpensiveConversation,
    ConversationRow cheapestConversation,

    List<BreakdownRow> byRequestKind,
    List<BreakdownRow> byModel,
    List<BreakdownRow> byProvider,
    List<BreakdownRow> bySource,
    List<BreakdownRow> bySessionKind,

    List<DailyPoint> daily,
    List<ConversationRow> topConversations
) {
}
