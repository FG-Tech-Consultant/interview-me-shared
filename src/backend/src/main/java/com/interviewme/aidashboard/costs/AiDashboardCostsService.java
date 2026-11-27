package com.interviewme.aidashboard.costs;

import com.interviewme.aichat.dto.telemetry.TelemetryFilter;
import com.interviewme.aichat.service.LlmTelemetryService;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.DailyRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.ModelRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.StageRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.StrategyRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.Totals;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 057 Lane A — read model of the Costs tab.
 *
 * <p>Sources: {@code llm_usage_event} (Spec 049 ledger, one row per LLM call) for totals, models and
 * the daily series; {@code rag_audit} (one row per answered RAG turn) for strategies and pipeline
 * stages. Everything is aggregated in Postgres; nothing here folds raw rows in Java (the daily
 * gap-fill touches at most 366 already-aggregated rows).
 *
 * <p>The RAGAS judge's own calls ({@code request_kind = RAGAS_EVAL}) are excluded, same rule as the
 * Spec 049 telemetry: grading is not conversation spend.
 *
 * <p><b>Codex calibration (trap T-3).</b> The codex-proxy answered {@code usage: 0}, so InterviewMe
 * stored chars/4 as input, 0 output and no price. Showing that as $0 would be false. Per
 * {@code ai-ledger/specs/007-openai-codex-pricing/spec.md} (calibration measured 2026-11-09): each
 * call really carries the stored input + ~15.1k tokens of Codex instructions, 12 288 of them served
 * from cache, and ~210 output tokens for a profile answer; the proxy runs GPT-6.1 Sol, listed at
 * $2 in / $0.10 cached / $10 out per million. A Codex row with {@code output_tokens = 0} is priced
 * that way and flagged estimated; a row that ever arrives with real output tokens keeps its own figures.
 */
@Service
@RequiredArgsConstructor
public class AiDashboardCostsService {

    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 365;

    // --- ai-ledger spec 007 calibration (see class javadoc) ---------------------------------
    static final int CODEX_EXTRA_INPUT_TOKENS = 15_100;
    static final int CODEX_CACHED_INPUT_TOKENS = 12_288;
    static final int CODEX_OUTPUT_TOKENS = 210;
    static final String CODEX_INPUT_PER_M = "2.00";
    static final String CODEX_CACHED_PER_M = "0.10";
    static final String CODEX_OUTPUT_PER_M = "10.00";

    /** Rows whose cost and tokens are replaced by the calibration. {@code %1$s} = table alias. */
    private static final String CODEX_EST = "(%1$s.provider = 'codex' AND COALESCE(%1$s.output_tokens, 0) = 0)";

    private static final String IN_ADJ = "(COALESCE(%1$s.input_tokens, 0) + CASE WHEN " + CODEX_EST
        + " THEN " + CODEX_EXTRA_INPUT_TOKENS + " ELSE 0 END)";
    private static final String OUT_ADJ = "(CASE WHEN " + CODEX_EST + " THEN " + CODEX_OUTPUT_TOKENS
        + " ELSE COALESCE(%1$s.output_tokens, 0) END)";
    private static final String COST_ADJ = "(CASE WHEN " + CODEX_EST + " THEN (("
        + "GREATEST(COALESCE(%1$s.input_tokens, 0) + " + CODEX_EXTRA_INPUT_TOKENS + " - " + CODEX_CACHED_INPUT_TOKENS
        + ", 0) * " + CODEX_INPUT_PER_M
        + " + " + CODEX_CACHED_INPUT_TOKENS + " * " + CODEX_CACHED_PER_M
        + " + " + CODEX_OUTPUT_TOKENS + " * " + CODEX_OUTPUT_PER_M
        + ") / 1000000.0)::numeric ELSE COALESCE(%1$s.est_total_cost, 0) END)";

    private static String codexEst(String alias) { return CODEX_EST.formatted(alias); }
    private static String inAdj(String alias) { return IN_ADJ.formatted(alias); }
    private static String outAdj(String alias) { return OUT_ADJ.formatted(alias); }
    private static String costAdj(String alias) { return COST_ADJ.formatted(alias); }

    private final NamedParameterJdbcTemplate jdbc;
    private final LlmTelemetryService telemetryService;

    @Transactional(readOnly = true)
    public CostsDashboardResponse costs(Long callerTenantId, int days) {
        int clamped = Math.max(MIN_DAYS, Math.min(MAX_DAYS, days));
        // Contract: platform-wide for the platform tenant, own tenant otherwise (Spec 049 rule).
        String scope = telemetryService.resolveScope(LlmTelemetryService.SCOPE_PLATFORM, callerTenantId);
        Long tenantId = LlmTelemetryService.SCOPE_PLATFORM.equals(scope) ? null : callerTenantId;

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = now.minusDays(clamped).truncatedTo(ChronoUnit.DAYS);
        Window w = new Window(tenantId, from, now);

        UsageTotals usage = usageTotals(w);
        List<String> estimates = new ArrayList<>();
        estimates.add("All costs are API list-price equivalents (interviewme.ai.pricing), not invoices: chat runs on "
            + "subscription proxies (claude-proxy, codex-proxy) whose marginal cost per call is ~0.");
        if (usage.codexEstimatedCalls() > 0) {
            estimates.add(("%d Codex call(s) are estimated: the codex-proxy reports no usage, so cost and tokens use the "
                + "ai-ledger spec 007 calibration (stored input + 15.1k Codex instruction tokens, 12 288 cached, "
                + "210 output, GPT-6.1 Sol list price $2 / $0.10 cached / $10 per M) = %s USD of the total.")
                .formatted(usage.codexEstimatedCalls(), usage.codexEstimatedCost().setScale(4, RoundingMode.HALF_UP)));
        }
        if (usage.unpricedCalls() > 0) {
            estimates.add(("%d call(s) used a model with no price in interviewme.ai.pricing and count as 0 USD, "
                + "so the total understates the list-price equivalent.").formatted(usage.unpricedCalls()));
        }
        estimates.add("Per-stage cost is not recorded: rag_audit.trace->'cost' holds one figure per turn "
            + "(input/output/total USD). The LLM answer call (llmAnswer) carries that cost; retrieval stages "
            + "are measured in time only.");
        estimates.add("Stage share is each stage's part of the summed stage time; some retrieval stages can run "
            + "in parallel, so stage times do not add up exactly to the turn's total time.");
        estimates.add("Strategy figures come from rag_audit (one row per RAG turn); totals come from llm_usage_event "
            + "(one row per LLM call), so the two turn counts can differ slightly.");
        estimates.add("The RAGAS judge's own calls (request_kind RAGAS_EVAL) are excluded from spend.");

        return new CostsDashboardResponse(
            clamped, scope, now, estimates,
            usage.totals(),
            byStrategy(w), byStage(w), byModel(w), daily(w, from.toLocalDate(), now.toLocalDate()));
    }

    // ------------------------------------------------------------------

    private record Window(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        /** WHERE fragment over {@code alias}; tenant predicate only in tenant scope. */
        String where(String alias) {
            return " AND " + alias + ".created_at >= :from AND " + alias + ".created_at < :to"
                + (tenantId == null ? "" : " AND " + alias + ".tenant_id = :tenantId");
        }

        MapSqlParameterSource params() {
            MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("from", from)
                .addValue("to", to)
                .addValue("evalKind", TelemetryFilter.RAGAS_EVAL_KIND);
            if (tenantId != null) p.addValue("tenantId", tenantId);
            return p;
        }
    }

    private record UsageTotals(Totals totals, long codexEstimatedCalls, BigDecimal codexEstimatedCost,
                               long unpricedCalls) {
    }

    private UsageTotals usageTotals(Window w) {
        String conv = "e.chat_session_id IS NOT NULL";
        String sql = """
            SELECT COALESCE(SUM(%2$s), 0)                                                   AS total_cost,
                   COUNT(DISTINCT e.chat_session_id)                                        AS conversations,
                   COUNT(DISTINCT (e.chat_session_id, COALESCE(e.turn_index, 1))) FILTER (WHERE %5$s) AS messages,
                   COALESCE(SUM(%2$s) FILTER (WHERE %5$s), 0)                               AS conv_cost,
                   COALESCE(SUM(%3$s) FILTER (WHERE %5$s), 0)                               AS conv_in,
                   COALESCE(SUM(%4$s) FILTER (WHERE %5$s), 0)                               AS conv_out,
                   COALESCE(AVG(e.latency_ms) FILTER (WHERE %5$s), 0)                       AS avg_latency,
                   COUNT(*) FILTER (WHERE %1$s)                                             AS codex_calls,
                   COALESCE(SUM(%2$s) FILTER (WHERE %1$s), 0)                               AS codex_cost,
                   COUNT(*) FILTER (WHERE NOT e.priced AND NOT %1$s)                        AS unpriced
            FROM llm_usage_event e
            WHERE e.request_kind <> :evalKind %6$s
            """.formatted(codexEst("e"), costAdj("e"), inAdj("e"), outAdj("e"), conv, w.where("e"));

        return jdbc.queryForObject(sql, w.params(), (rs, i) -> {
            long conversations = rs.getLong("conversations");
            long messages = rs.getLong("messages");
            BigDecimal convCost = nz(rs.getBigDecimal("conv_cost"));
            Totals totals = new Totals(
                messages,
                conversations,
                scale(nz(rs.getBigDecimal("total_cost"))),
                conversations == 0 ? BigDecimal.ZERO
                    : convCost.divide(BigDecimal.valueOf(conversations), 8, RoundingMode.HALF_UP),
                conversations == 0 ? 0 : (double) messages / conversations,
                messages == 0 ? 0 : rs.getDouble("conv_in") / messages,
                messages == 0 ? 0 : rs.getDouble("conv_out") / messages,
                rs.getDouble("avg_latency"));
            return new UsageTotals(totals, rs.getLong("codex_calls"), nz(rs.getBigDecimal("codex_cost")),
                rs.getLong("unpriced"));
        });
    }

    private List<StrategyRow> byStrategy(Window w) {
        String sql = """
            SELECT COALESCE(r.requested_strategy, r.resolved_path, 'unknown')               AS strategy,
                   COUNT(*)                                                                 AS turns,
                   COUNT(*) * 100.0 / SUM(COUNT(*)) OVER ()                                 AS share,
                   AVG(%1$s)                                                                AS avg_cost,
                   COALESCE(AVG(r.total_ms), 0)                                             AS avg_ms,
                   COALESCE(PERCENTILE_CONT(0.9) WITHIN GROUP (ORDER BY r.total_ms), 0)     AS p90_ms,
                   AVG(%2$s)                                                                AS avg_in,
                   AVG(%3$s)                                                                AS avg_out
            FROM rag_audit r
            WHERE 1 = 1 %4$s
            GROUP BY 1
            ORDER BY avg_cost DESC NULLS LAST, turns DESC
            LIMIT 50
            """.formatted(costAdj("r"), inAdj("r"), outAdj("r"), w.where("r"));
        return jdbc.query(sql, w.params(), (rs, i) -> new StrategyRow(
            rs.getString("strategy"),
            rs.getLong("turns"),
            rs.getDouble("share"),
            scale(nz(rs.getBigDecimal("avg_cost"))),
            rs.getDouble("avg_ms"),
            rs.getDouble("p90_ms"),
            rs.getDouble("avg_in"),
            rs.getDouble("avg_out")));
    }

    private List<StageRow> byStage(Window w) {
        String sql = """
            WITH s AS (
                SELECT kv.key AS stage, (kv.value #>> '{}')::double precision AS ms
                FROM rag_audit r
                CROSS JOIN LATERAL jsonb_each(r.trace -> 'stageLatencies') kv
                WHERE jsonb_typeof(r.trace -> 'stageLatencies') = 'object'
                  AND jsonb_typeof(kv.value) = 'number' %s
            )
            SELECT stage,
                   COUNT(*)                                                     AS samples,
                   AVG(ms)                                                      AS avg_ms,
                   PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY ms)              AS p50_ms,
                   PERCENTILE_CONT(0.9) WITHIN GROUP (ORDER BY ms)              AS p90_ms,
                   COALESCE(SUM(ms) * 100.0 / NULLIF(SUM(SUM(ms)) OVER (), 0), 0) AS share
            FROM s
            GROUP BY stage
            ORDER BY share DESC, stage
            LIMIT 50
            """.formatted(w.where("r"));
        return jdbc.query(sql, w.params(), (rs, i) -> new StageRow(
            rs.getString("stage"),
            rs.getLong("samples"),
            rs.getDouble("avg_ms"),
            rs.getDouble("p50_ms"),
            rs.getDouble("p90_ms"),
            rs.getDouble("share"),
            null));
    }

    private List<ModelRow> byModel(Window w) {
        String sql = """
            SELECT e.provider, e.model,
                   COUNT(*)                     AS calls,
                   COALESCE(SUM(%2$s), 0)       AS in_tokens,
                   COALESCE(SUM(%3$s), 0)       AS out_tokens,
                   COALESCE(SUM(%4$s), 0)       AS cost,
                   BOOL_OR(%1$s)                AS estimated
            FROM llm_usage_event e
            WHERE e.request_kind <> :evalKind %5$s
            GROUP BY e.provider, e.model
            ORDER BY cost DESC, calls DESC
            LIMIT 50
            """.formatted(codexEst("e"), inAdj("e"), outAdj("e"), costAdj("e"), w.where("e"));
        return jdbc.query(sql, w.params(), (rs, i) -> new ModelRow(
            rs.getString("provider"),
            rs.getString("model"),
            rs.getLong("calls"),
            rs.getLong("in_tokens"),
            rs.getLong("out_tokens"),
            scale(nz(rs.getBigDecimal("cost"))),
            rs.getBoolean("estimated")));
    }

    private List<DailyRow> daily(Window w, LocalDate firstDay, LocalDate lastDay) {
        String sql = """
            SELECT (e.created_at AT TIME ZONE 'UTC')::date                                       AS day,
                   COUNT(DISTINCT (e.chat_session_id, COALESCE(e.turn_index, 1)))
                       FILTER (WHERE e.chat_session_id IS NOT NULL)                              AS messages,
                   COALESCE(SUM(%s), 0)                                                          AS cost
            FROM llm_usage_event e
            WHERE e.request_kind <> :evalKind %s
            GROUP BY 1
            ORDER BY 1
            """.formatted(costAdj("e"), w.where("e"));
        Map<LocalDate, DailyRow> byDay = new LinkedHashMap<>();
        jdbc.query(sql, w.params(), (ResultSet rs) -> {
            LocalDate day = rs.getObject("day", LocalDate.class);
            byDay.put(day, new DailyRow(day, rs.getLong("messages"), scale(nz(rs.getBigDecimal("cost")))));
        });
        List<DailyRow> out = new ArrayList<>();
        for (LocalDate d = firstDay; !d.isAfter(lastDay); d = d.plusDays(1)) {
            out.add(byDay.getOrDefault(d, new DailyRow(d, 0, BigDecimal.ZERO)));
        }
        return out;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(8, RoundingMode.HALF_UP);
    }
}
