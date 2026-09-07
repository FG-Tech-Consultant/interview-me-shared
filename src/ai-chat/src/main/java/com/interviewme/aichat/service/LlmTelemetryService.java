package com.interviewme.aichat.service;

import com.interviewme.aichat.config.TelemetryProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.telemetry.ConversationDetail;
import com.interviewme.aichat.dto.telemetry.ConversationRow;
import com.interviewme.aichat.dto.telemetry.TelemetryFilter;
import com.interviewme.aichat.dto.telemetry.TelemetryOverview;
import com.interviewme.aichat.dto.telemetry.TurnEvent;
import com.interviewme.aichat.repository.LlmTelemetryRepository;
import com.interviewme.aichat.repository.LlmTelemetryRepository.ConversationOrder;
import com.interviewme.aichat.repository.LlmTelemetryRepository.Dimension;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Spec 049 — read model behind the admin LLM telemetry dashboard, plus the one-off
 * historical cost backfill.
 *
 * <p>This service owns the two policy decisions the repository deliberately does not:
 * <b>how far back</b> a request may look (clamped to {@code app.telemetry.max-days}),
 * and <b>whose data</b> it may see. Platform scope — a null tenant id, meaning "all
 * tenants" — is granted only to admins of the configured platform tenant; everyone
 * else is silently downgraded, and the effective scope travels back in the payload so
 * the UI cannot mislabel what it is showing.
 *
 * <p>All aggregation happens in Postgres. Nothing here folds event rows in Java.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LlmTelemetryService {

    public static final String SCOPE_TENANT = "tenant";
    public static final String SCOPE_PLATFORM = "platform";

    /** How many conversations the overview carries for the "most expensive" table. */
    private static final int TOP_CONVERSATIONS = 20;
    /** Breakdown rows per dimension — enough to be complete, bounded against cardinality blowups. */
    private static final int BREAKDOWN_LIMIT = 50;

    private final LlmTelemetryRepository repository;
    private final LlmPricingService pricingService;
    private final TelemetryProperties properties;

    // ------------------------------------------------------------------
    // Scope & period
    // ------------------------------------------------------------------

    /**
     * True when this tenant's admins may request platform-wide scope.
     * The controller uses it both to authorise and to decide whether to render the
     * scope toggle at all.
     */
    public boolean canUsePlatformScope(Long tenantId) {
        return tenantId != null && tenantId.equals(properties.getPlatformTenantId());
    }

    /**
     * Resolves the effective scope. A caller asking for platform scope without the
     * right is downgraded rather than rejected — the dashboard stays usable, and the
     * echoed scope tells them exactly what they got.
     */
    public String resolveScope(String requestedScope, Long callerTenantId) {
        if (SCOPE_PLATFORM.equalsIgnoreCase(requestedScope) && canUsePlatformScope(callerTenantId)) {
            return SCOPE_PLATFORM;
        }
        return SCOPE_TENANT;
    }

    /** Builds the repository filter for an already-resolved scope. */
    public TelemetryFilter buildFilter(String effectiveScope, Long callerTenantId, int days,
                                       String requestKind, String model, String sessionKind) {
        int clampedDays = clampDays(days);
        OffsetDateTime to = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = to.minusDays(clampedDays).truncatedTo(ChronoUnit.DAYS);
        Long tenantId = SCOPE_PLATFORM.equals(effectiveScope) ? null : callerTenantId;
        return new TelemetryFilter(tenantId, from, to, requestKind, model, sessionKind);
    }

    public int clampDays(int days) {
        if (days <= 0) return properties.getDefaultDays();
        return Math.min(days, properties.getMaxDays());
    }

    // ------------------------------------------------------------------
    // Overview
    // ------------------------------------------------------------------

    /**
     * The whole dashboard in one round trip (US-1..US-6). Ten aggregate queries is
     * cheaper than ten HTTP round trips, and they all hit the same period-bounded
     * indexes.
     */
    @Transactional(readOnly = true)
    public TelemetryOverview overview(String effectiveScope, TelemetryFilter filter,
                                      boolean platformScopeAvailable) {
        List<ConversationRow> mostExpensive =
            repository.conversations(filter, ConversationOrder.COST_DESC, 1, 0);
        List<ConversationRow> cheapest =
            repository.conversations(filter, ConversationOrder.COST_ASC, 1, 0);

        int days = (int) ChronoUnit.DAYS.between(filter.from(), filter.to());

        return new TelemetryOverview(
            effectiveScope,
            platformScopeAvailable,
            filter.from(),
            filter.to(),
            Math.max(days, 1),
            repository.totals(filter),
            repository.conversationStats(filter),
            mostExpensive.isEmpty() ? null : mostExpensive.get(0),
            cheapest.isEmpty() ? null : cheapest.get(0),
            repository.breakdown(filter, Dimension.REQUEST_KIND, BREAKDOWN_LIMIT),
            repository.breakdown(filter, Dimension.MODEL, BREAKDOWN_LIMIT),
            repository.breakdown(filter, Dimension.PROVIDER, BREAKDOWN_LIMIT),
            repository.breakdown(filter, Dimension.SOURCE, BREAKDOWN_LIMIT),
            repository.breakdown(filter, Dimension.SESSION_KIND, BREAKDOWN_LIMIT),
            repository.daily(filter),
            repository.conversations(filter, ConversationOrder.COST_DESC, TOP_CONVERSATIONS, 0));
    }

    // ------------------------------------------------------------------
    // Conversations
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ConversationRow> conversations(TelemetryFilter filter, String sort, int page, int size) {
        int boundedSize = Math.min(Math.max(size, 1), 200);
        return repository.conversations(filter, parseOrder(sort), boundedSize, page * boundedSize);
    }

    @Transactional(readOnly = true)
    public long countConversations(TelemetryFilter filter) {
        return repository.countConversations(filter);
    }

    /**
     * Drill-down. {@code tenantId} is passed through as an ownership check, so a
     * tenant admin cannot read a conversation belonging to another tenant by id.
     * Returns null when the conversation has no events visible to the caller.
     */
    @Transactional(readOnly = true)
    public ConversationDetail conversationDetail(Long sessionId, Long tenantId) {
        ConversationRow summary = repository.conversation(sessionId, tenantId);
        if (summary == null || summary.sessionId() == null) {
            return null;
        }
        List<TurnEvent> events = repository.sessionEvents(sessionId, tenantId);
        return new ConversationDetail(summary, events);
    }

    /** CSV of the conversation rollup for offline auditing (US-7). */
    @Transactional(readOnly = true)
    public String conversationsCsv(TelemetryFilter filter, int limit) {
        List<ConversationRow> rows =
            repository.conversations(filter, ConversationOrder.COST_DESC, Math.min(limit, 10_000), 0);

        StringBuilder sb = new StringBuilder(
            "session_id,session_kind,questions,events,input_tokens,output_tokens,total_tokens,"
                + "est_cost_usd,tokens_per_question,cost_per_question,first_event_at,last_event_at,models\n");

        for (ConversationRow r : rows) {
            long questions = Math.max(r.questions(), 1);
            BigDecimal costPerQuestion = r.costUsd()
                .divide(BigDecimal.valueOf(questions), 8, java.math.RoundingMode.HALF_UP);
            sb.append(r.sessionId()).append(',')
                .append(csv(r.sessionKind())).append(',')
                .append(r.questions()).append(',')
                .append(r.events()).append(',')
                .append(r.inputTokens()).append(',')
                .append(r.outputTokens()).append(',')
                .append(r.totalTokens()).append(',')
                .append(r.costUsd().toPlainString()).append(',')
                .append(r.totalTokens() / questions).append(',')
                .append(costPerQuestion.toPlainString()).append(',')
                .append(r.firstEventAt() == null ? "" : r.firstEventAt()).append(',')
                .append(r.lastEventAt() == null ? "" : r.lastEventAt()).append(',')
                .append(csv(r.models()))
                .append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Historical cost backfill (US-9)
    // ------------------------------------------------------------------

    /**
     * Reprices rows written before Spec 049 (or by a model that had no price entry at
     * the time). Idempotent: only {@code priced = FALSE} rows are considered, and each
     * successfully priced row is flipped to {@code TRUE}, so a second run is a no-op.
     * Rows whose model is still unpriced stay {@code FALSE} and are skipped forever —
     * they are reported back so the operator knows to add the missing price entry.
     *
     * <p>Runs in its own transaction (never inherits a read-only one) and walks the
     * table in id order so a crash mid-way loses nothing.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BackfillResult backfillCosts() {
        long afterId = 0L;
        int priced = 0;
        int skippedUnpriced = 0;
        int scanned = 0;

        while (scanned < properties.getBackfillMaxRows()) {
            List<LlmTelemetryRepository.UnpricedRow> batch =
                repository.unpricedBatch(afterId, properties.getBackfillBatchSize());
            if (batch.isEmpty()) {
                break;
            }
            for (LlmTelemetryRepository.UnpricedRow row : batch) {
                scanned++;
                afterId = Math.max(afterId, row.id());
                CostEstimate estimate =
                    pricingService.estimate(row.model(), row.inputTokens(), row.outputTokens());
                if (estimate == null || estimate.unpriced()) {
                    skippedUnpriced++;
                    continue;
                }
                repository.applyCost(row.id(),
                    estimate.inputUsd(), estimate.outputUsd(), estimate.totalUsd(),
                    estimate.pricingModel());
                priced++;
            }
        }
        log.info("telemetry cost backfill done scanned={} priced={} stillUnpriced={}",
            scanned, priced, skippedUnpriced);
        return new BackfillResult(scanned, priced, skippedUnpriced);
    }

    /** Outcome of one backfill invocation. */
    public record BackfillResult(int scanned, int priced, int stillUnpriced) {
    }

    // ------------------------------------------------------------------

    private ConversationOrder parseOrder(String sort) {
        if (sort == null) return ConversationOrder.COST_DESC;
        return switch (sort.toLowerCase()) {
            case "cost_asc", "cheapest" -> ConversationOrder.COST_ASC;
            case "tokens", "tokens_desc" -> ConversationOrder.TOKENS_DESC;
            case "recent" -> ConversationOrder.RECENT;
            default -> ConversationOrder.COST_DESC;
        };
    }

    /** Minimal RFC-4180 escaping — model lists are comma-separated, so this matters. */
    private static String csv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}
