package com.interviewme.aichat.repository;

import com.interviewme.aichat.dto.telemetry.BreakdownRow;
import com.interviewme.aichat.dto.telemetry.ConversationRow;
import com.interviewme.aichat.dto.telemetry.ConversationStats;
import com.interviewme.aichat.dto.telemetry.DailyPoint;
import com.interviewme.aichat.dto.telemetry.TelemetryFilter;
import com.interviewme.aichat.dto.telemetry.TelemetryTotals;
import com.interviewme.aichat.dto.telemetry.TurnEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 049 — analytical reads over {@code llm_usage_event}.
 *
 * <p>Written as a hand-rolled {@code EntityManager} repository rather than a Spring
 * Data interface for two reasons:
 *
 * <ol>
 *   <li>Five of the six filters are <b>optional</b>. Expressing that declaratively means
 *       {@code (CAST(:kind AS text) IS NULL OR request_kind = ...)} on every query —
 *       unreadable, and it defeats the partial indexes. Here the WHERE clause is
 *       assembled from only the predicates actually supplied.</li>
 *   <li>The conversation statistics need a CTE plus {@code percentile_cont}, which has
 *       no JPQL equivalent, and native-query interface projections bind by result-set
 *       alias casing that has shifted between Hibernate versions. Positional reads with
 *       explicit converters are boring and stable.</li>
 * </ol>
 *
 * <p>Every method aggregates <b>in the database</b> — no method here returns raw event
 * rows for the application to fold (Constitution performance rule). The one paginated
 * row-returning method ({@link #conversations}) is already a GROUP BY rollup and is
 * LIMIT-bounded.
 *
 * <p>This class makes no authorisation decisions. A null {@link TelemetryFilter#tenantId()}
 * means platform scope, and only {@code LlmTelemetryService} may construct one.
 */
@Repository
public class LlmTelemetryRepository {

    /**
     * Dimensions a breakdown may group by. An enum — never a caller-supplied string —
     * because the value is interpolated into SQL as a column name.
     */
    public enum Dimension {
        REQUEST_KIND("request_kind"),
        MODEL("model"),
        PROVIDER("provider"),
        SOURCE("source"),
        SESSION_KIND("session_kind");

        private final String column;

        Dimension(String column) {
            this.column = column;
        }
    }

    /** Sort orders for the conversations rollup. Also enum-gated for the same reason. */
    public enum ConversationOrder {
        COST_DESC("cost DESC NULLS LAST"),
        COST_ASC("cost ASC NULLS LAST"),
        TOKENS_DESC("tokens DESC NULLS LAST"),
        RECENT("last_event_at DESC");

        private final String clause;

        ConversationOrder(String clause) {
            this.clause = clause;
        }
    }

    /**
     * Per-conversation rollup shared by the stats, extremes and table queries.
     * Kept in one place so "what a conversation costs" is defined exactly once.
     */
    private static final String CONVERSATION_CTE = """
        WITH conv AS (
            SELECT chat_session_id                                AS session_id,
                   MIN(session_kind)                              AS session_kind,
                   COUNT(DISTINCT COALESCE(turn_index, 1))        AS questions,
                   COUNT(*)                                       AS events,
                   SUM(input_tokens)                              AS in_tokens,
                   SUM(output_tokens)                             AS out_tokens,
                   SUM(total_tokens)                              AS tokens,
                   SUM(est_total_cost)                            AS cost,
                   MIN(created_at)                                AS first_event_at,
                   MAX(created_at)                                AS last_event_at,
                   STRING_AGG(DISTINCT model, ', ')               AS models
            FROM llm_usage_event
            WHERE chat_session_id IS NOT NULL %s
            GROUP BY chat_session_id
        )
        """;

    @PersistenceContext
    private EntityManager em;

    // ------------------------------------------------------------------
    // Totals
    // ------------------------------------------------------------------

    /** Period-wide rollup across all events, conversational or not (US-1). */
    public TelemetryTotals totals(TelemetryFilter filter) {
        Predicates p = predicates(filter);
        String sql = """
            SELECT COUNT(*)                                             AS events,
                   COUNT(DISTINCT chat_session_id)                      AS conversations,
                   COUNT(DISTINCT user_id)                              AS users,
                   COALESCE(SUM(input_tokens), 0)                       AS in_tokens,
                   COALESCE(SUM(output_tokens), 0)                      AS out_tokens,
                   COALESCE(SUM(total_tokens), 0)                       AS tokens,
                   COALESCE(SUM(est_total_cost), 0)                     AS cost,
                   COALESCE(AVG(latency_ms), 0)                         AS avg_latency,
                   COALESCE(SUM(CASE WHEN priced THEN 0 ELSE 1 END), 0) AS unpriced
            FROM llm_usage_event
            WHERE 1 = 1 %s
            """.formatted(p.where());

        Object[] r = (Object[]) bind(em.createNativeQuery(sql), p).getSingleResult();
        return new TelemetryTotals(
            asLong(r[0]), asLong(r[1]), asLong(r[2]),
            asLong(r[3]), asLong(r[4]), asLong(r[5]),
            asBigDecimal(r[6]), asDouble(r[7]), asLong(r[8]));
    }

    // ------------------------------------------------------------------
    // Per-conversation / per-question distribution
    // ------------------------------------------------------------------

    /**
     * The per-interview and per-question distribution (US-2, US-3).
     *
     * <p>Per-question figures divide the period totals by the period's question count
     * (Σ/Σ), which is the weighted mean. Averaging per-conversation ratios instead
     * would give a 1-question session the same weight as a 40-question one.
     */
    public ConversationStats conversationStats(TelemetryFilter filter) {
        Predicates p = predicates(filter);
        String sql = CONVERSATION_CTE.formatted(p.where()) + """
            SELECT COUNT(*)                                                              AS conversations,
                   COALESCE(AVG(tokens), 0)                                              AS avg_tokens,
                   COALESCE(MIN(tokens), 0)                                              AS min_tokens,
                   COALESCE(MAX(tokens), 0)                                              AS max_tokens,
                   COALESCE(PERCENTILE_CONT(0.5)  WITHIN GROUP (ORDER BY tokens), 0)     AS median_tokens,
                   COALESCE(PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY tokens), 0)     AS p95_tokens,
                   COALESCE(AVG(in_tokens), 0)                                           AS avg_in,
                   COALESCE(AVG(out_tokens), 0)                                          AS avg_out,
                   COALESCE(AVG(cost), 0)                                                AS avg_cost,
                   COALESCE(MIN(cost), 0)                                                AS min_cost,
                   COALESCE(MAX(cost), 0)                                                AS max_cost,
                   COALESCE(PERCENTILE_CONT(0.5)  WITHIN GROUP (ORDER BY cost::double precision), 0) AS median_cost,
                   COALESCE(PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY cost::double precision), 0) AS p95_cost,
                   COALESCE(AVG(questions), 0)                                           AS avg_questions,
                   COALESCE(MAX(questions), 0)                                           AS max_questions,
                   COALESCE(AVG(events), 0)                                              AS avg_events,
                   COALESCE(SUM(tokens)::numeric     / NULLIF(SUM(questions), 0), 0)     AS tokens_per_q,
                   COALESCE(SUM(in_tokens)::numeric  / NULLIF(SUM(questions), 0), 0)     AS in_per_q,
                   COALESCE(SUM(out_tokens)::numeric / NULLIF(SUM(questions), 0), 0)     AS out_per_q,
                   COALESCE(SUM(cost)                / NULLIF(SUM(questions), 0), 0)     AS cost_per_q
            FROM conv
            """;

        Object[] r = (Object[]) bind(em.createNativeQuery(sql), p).getSingleResult();
        return new ConversationStats(
            asLong(r[0]),
            asDouble(r[1]), asLong(r[2]), asLong(r[3]), asDouble(r[4]), asDouble(r[5]),
            asDouble(r[6]), asDouble(r[7]),
            asBigDecimal(r[8]), asBigDecimal(r[9]), asBigDecimal(r[10]),
            asBigDecimal(r[11]), asBigDecimal(r[12]),
            asDouble(r[13]), asLong(r[14]), asDouble(r[15]),
            asDouble(r[16]), asDouble(r[17]), asDouble(r[18]), asBigDecimal(r[19]));
    }

    /**
     * Conversation rollups, ordered and LIMIT-bounded. Powers the table (US-4),
     * the CSV export (US-7) and — with {@code limit = 1} — the extremes.
     */
    public List<ConversationRow> conversations(TelemetryFilter filter, ConversationOrder order,
                                               int limit, int offset) {
        Predicates p = predicates(filter);
        String sql = CONVERSATION_CTE.formatted(p.where()) + """
            SELECT session_id, session_kind, questions, events,
                   in_tokens, out_tokens, tokens, COALESCE(cost, 0),
                   first_event_at, last_event_at, models
            FROM conv
            ORDER BY %s
            LIMIT :limit OFFSET :offset
            """.formatted(order.clause);

        Query q = bind(em.createNativeQuery(sql), p)
            .setParameter("limit", Math.max(1, limit))
            .setParameter("offset", Math.max(0, offset));

        List<ConversationRow> out = new ArrayList<>();
        for (Object row : q.getResultList()) {
            Object[] r = (Object[]) row;
            out.add(new ConversationRow(
                asLong(r[0]), (String) r[1], asLong(r[2]), asLong(r[3]),
                asLong(r[4]), asLong(r[5]), asLong(r[6]), asBigDecimal(r[7]),
                asOffsetDateTime(r[8]), asOffsetDateTime(r[9]), (String) r[10]));
        }
        return out;
    }

    /** Total number of conversations matching the filter — for pagination. */
    public long countConversations(TelemetryFilter filter) {
        Predicates p = predicates(filter);
        String sql = """
            SELECT COUNT(DISTINCT chat_session_id)
            FROM llm_usage_event
            WHERE chat_session_id IS NOT NULL %s
            """.formatted(p.where());
        return asLong(bind(em.createNativeQuery(sql), p).getSingleResult());
    }

    // ------------------------------------------------------------------
    // Breakdowns & trend
    // ------------------------------------------------------------------

    /** GROUP BY one whitelisted dimension, most expensive first (US-5). */
    public List<BreakdownRow> breakdown(TelemetryFilter filter, Dimension dimension, int limit) {
        Predicates p = predicates(filter);
        String column = dimension.column;
        String sql = """
            SELECT COALESCE(%1$s, 'unknown')        AS key,
                   COUNT(*)                          AS events,
                   COUNT(DISTINCT chat_session_id)   AS conversations,
                   COALESCE(SUM(input_tokens), 0)    AS in_tokens,
                   COALESCE(SUM(output_tokens), 0)   AS out_tokens,
                   COALESCE(SUM(total_tokens), 0)    AS tokens,
                   COALESCE(SUM(est_total_cost), 0)  AS cost,
                   COALESCE(AVG(total_tokens), 0)    AS avg_tokens,
                   COALESCE(AVG(latency_ms), 0)      AS avg_latency
            FROM llm_usage_event
            WHERE 1 = 1 %2$s
            GROUP BY COALESCE(%1$s, 'unknown')
            ORDER BY cost DESC, tokens DESC
            LIMIT :limit
            """.formatted(column, p.where());

        Query q = bind(em.createNativeQuery(sql), p).setParameter("limit", Math.max(1, limit));

        List<BreakdownRow> out = new ArrayList<>();
        for (Object row : q.getResultList()) {
            Object[] r = (Object[]) row;
            out.add(new BreakdownRow(
                (String) r[0], asLong(r[1]), asLong(r[2]),
                asLong(r[3]), asLong(r[4]), asLong(r[5]),
                asBigDecimal(r[6]), asDouble(r[7]), asDouble(r[8])));
        }
        return out;
    }

    /** Daily consumption/cost trend in UTC days (US-6). */
    public List<DailyPoint> daily(TelemetryFilter filter) {
        Predicates p = predicates(filter);
        String sql = """
            SELECT (created_at AT TIME ZONE 'UTC')::date  AS day,
                   COUNT(*)                                AS events,
                   COUNT(DISTINCT chat_session_id)         AS conversations,
                   COALESCE(SUM(input_tokens), 0)          AS in_tokens,
                   COALESCE(SUM(output_tokens), 0)         AS out_tokens,
                   COALESCE(SUM(total_tokens), 0)          AS tokens,
                   COALESCE(SUM(est_total_cost), 0)        AS cost
            FROM llm_usage_event
            WHERE 1 = 1 %s
            GROUP BY 1
            ORDER BY 1
            """.formatted(p.where());

        List<DailyPoint> out = new ArrayList<>();
        for (Object row : bind(em.createNativeQuery(sql), p).getResultList()) {
            Object[] r = (Object[]) row;
            out.add(new DailyPoint(
                asLocalDate(r[0]), asLong(r[1]), asLong(r[2]),
                asLong(r[3]), asLong(r[4]), asLong(r[5]), asBigDecimal(r[6])));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Drill-down
    // ------------------------------------------------------------------

    /**
     * Every LLM call of one conversation, ordered by question then time.
     * {@code tenantId} is applied as a defence-in-depth ownership check — a tenant
     * admin cannot read another tenant's conversation by guessing its id.
     */
    public List<TurnEvent> sessionEvents(Long sessionId, Long tenantId) {
        StringBuilder sql = new StringBuilder("""
            SELECT id, turn_index, request_kind, provider, model, source,
                   input_tokens, output_tokens, total_tokens,
                   COALESCE(est_total_cost, 0), latency_ms, priced, created_at
            FROM llm_usage_event
            WHERE chat_session_id = :sessionId
            """);
        if (tenantId != null) {
            sql.append(" AND tenant_id = :tenantId");
        }
        sql.append(" ORDER BY COALESCE(turn_index, 0), created_at");

        Query q = em.createNativeQuery(sql.toString()).setParameter("sessionId", sessionId);
        if (tenantId != null) {
            q.setParameter("tenantId", tenantId);
        }

        List<TurnEvent> out = new ArrayList<>();
        for (Object row : q.getResultList()) {
            Object[] r = (Object[]) row;
            out.add(new TurnEvent(
                asLong(r[0]), r[1] == null ? null : (int) asLong(r[1]),
                (String) r[2], (String) r[3], (String) r[4], (String) r[5],
                (int) asLong(r[6]), (int) asLong(r[7]), (int) asLong(r[8]),
                asBigDecimal(r[9]), r[10] == null ? null : (int) asLong(r[10]),
                Boolean.TRUE.equals(r[11]), asOffsetDateTime(r[12])));
        }
        return out;
    }

    /** Single-conversation rollup for the drill-down header. Null when not found. */
    public ConversationRow conversation(Long sessionId, Long tenantId) {
        TelemetryFilter f = new TelemetryFilter(tenantId, null, null, null, null, null);
        Predicates p = predicates(f);
        String sql = CONVERSATION_CTE.formatted(p.where() + " AND chat_session_id = :sessionId") + """
            SELECT session_id, session_kind, questions, events,
                   in_tokens, out_tokens, tokens, COALESCE(cost, 0),
                   first_event_at, last_event_at, models
            FROM conv
            """;
        Query q = bind(em.createNativeQuery(sql), p).setParameter("sessionId", sessionId);
        List<?> rows = q.getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Object[] r = (Object[]) rows.get(0);
        return new ConversationRow(
            asLong(r[0]), (String) r[1], asLong(r[2]), asLong(r[3]),
            asLong(r[4]), asLong(r[5]), asLong(r[6]), asBigDecimal(r[7]),
            asOffsetDateTime(r[8]), asOffsetDateTime(r[9]), (String) r[10]);
    }

    // ------------------------------------------------------------------
    // Historical cost backfill (US-9)
    // ------------------------------------------------------------------

    /** One batch of not-yet-priced rows, id-ordered so the backfill can resume. */
    public List<UnpricedRow> unpricedBatch(long afterId, int limit) {
        String sql = """
            SELECT id, model, input_tokens, output_tokens
            FROM llm_usage_event
            WHERE priced = FALSE AND id > :afterId
            ORDER BY id
            LIMIT :limit
            """;
        Query q = em.createNativeQuery(sql)
            .setParameter("afterId", afterId)
            .setParameter("limit", limit);

        List<UnpricedRow> out = new ArrayList<>();
        for (Object row : q.getResultList()) {
            Object[] r = (Object[]) row;
            out.add(new UnpricedRow(asLong(r[0]), (String) r[1], (int) asLong(r[2]), (int) asLong(r[3])));
        }
        return out;
    }

    /** Writes a computed cost onto one historical row. */
    public void applyCost(Long id, BigDecimal in, BigDecimal out, BigDecimal total, String pricingModel) {
        em.createNativeQuery("""
                UPDATE llm_usage_event
                   SET est_input_cost = :in, est_output_cost = :out, est_total_cost = :total,
                       pricing_model = :pricingModel, priced = TRUE
                 WHERE id = :id
                """)
            .setParameter("in", in)
            .setParameter("out", out)
            .setParameter("total", total)
            .setParameter("pricingModel", pricingModel)
            .setParameter("id", id)
            .executeUpdate();
    }

    /** A historical row awaiting a cost estimate. */
    public record UnpricedRow(Long id, String model, int inputTokens, int outputTokens) {
    }

    // ------------------------------------------------------------------
    // Filter assembly
    // ------------------------------------------------------------------

    private record Predicates(String where, Map<String, Object> params) {
    }

    /**
     * Builds the shared WHERE fragment. Only supplied predicates are emitted, so an
     * unfiltered query stays a clean range scan on {@code (tenant_id, created_at)}.
     */
    private Predicates predicates(TelemetryFilter f) {
        StringBuilder sb = new StringBuilder();
        Map<String, Object> params = new LinkedHashMap<>();

        if (f.tenantId() != null) {
            sb.append(" AND tenant_id = :tenantId");
            params.put("tenantId", f.tenantId());
        }
        if (f.from() != null) {
            sb.append(" AND created_at >= :from");
            params.put("from", f.from());
        }
        if (f.to() != null) {
            sb.append(" AND created_at < :to");
            params.put("to", f.to());
        }
        if (hasText(f.requestKind())) {
            sb.append(" AND request_kind = :requestKind");
            params.put("requestKind", f.requestKind());
        }
        if (hasText(f.model())) {
            sb.append(" AND model = :model");
            params.put("model", f.model());
        }
        if (hasText(f.sessionKind())) {
            sb.append(" AND session_kind = :sessionKind");
            params.put("sessionKind", f.sessionKind());
        }
        // Spec 050 — keep the RAGAS judge's own calls out of spend reporting.
        if (f.excludeEvalTraffic()) {
            sb.append(" AND request_kind <> :evalKind");
            params.put("evalKind", TelemetryFilter.RAGAS_EVAL_KIND);
        }
        return new Predicates(sb.toString(), params);
    }

    private Query bind(Query query, Predicates p) {
        p.params().forEach(query::setParameter);
        return query;
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    // ------------------------------------------------------------------
    // Result converters — Postgres/Hibernate hand back a mix of Long,
    // BigInteger, BigDecimal, Double, Timestamp and OffsetDateTime for these
    // aggregates depending on the expression; normalise once, here.
    // ------------------------------------------------------------------

    private static long asLong(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number n) return n.longValue();
        return Long.parseLong(o.toString());
    }

    private static double asDouble(Object o) {
        if (o == null) return 0d;
        if (o instanceof Number n) return n.doubleValue();
        return Double.parseDouble(o.toString());
    }

    private static BigDecimal asBigDecimal(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        if (o instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(o.toString());
    }

    private static OffsetDateTime asOffsetDateTime(Object o) {
        if (o == null) return null;
        if (o instanceof OffsetDateTime odt) return odt;
        if (o instanceof Timestamp ts) return ts.toInstant().atOffset(ZoneOffset.UTC);
        if (o instanceof Instant i) return i.atOffset(ZoneOffset.UTC);
        return null;
    }

    private static LocalDate asLocalDate(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof LocalDate ld) return ld;
        if (o instanceof Timestamp ts) return ts.toLocalDateTime().toLocalDate();
        return LocalDate.parse(o.toString());
    }

    /** Rounds a cost to a display-friendly 6dp without losing sub-cent precision. */
    public static BigDecimal scaleCost(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(6, RoundingMode.HALF_UP);
    }
}
