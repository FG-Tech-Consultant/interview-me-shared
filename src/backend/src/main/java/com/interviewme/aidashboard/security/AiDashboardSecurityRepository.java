package com.interviewme.aidashboard.security;

import com.interviewme.aidashboard.security.InjectionPatterns.Category;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spec 057 Lane C — read-only aggregates for the Security tab.
 *
 * <p>Every query returns counts. No query selects {@code chat_message.content},
 * {@code rag_audit.question} or any text column, and nothing here is logged (trap T-6).
 * {@code tenantId == null} means platform scope (all tenants).
 */
@Repository
@RequiredArgsConstructor
public class AiDashboardSecurityRepository {

    /**
     * Spec 045 test-mode keys (frontend {@code GUARDRAIL_KEYS} + the keys the playbook lists).
     * {@code disabledGuardrails} arrives from the request, and with public test mode on, from
     * anyone — so a key outside this list is reported as {@code other}, never echoed.
     */
    static final Set<String> KNOWN_GUARDRAIL_KEYS = Set.of(
        "role", "instructions", "scope", "blockedTopics", "personalData", "offTopic", "identity",
        "beyondWork", "antiInjection", "contextOnly", "noMarkdown", "evidenceAnchoring",
        "candidateRepresentation", "careerIndex", "conversationIntegrity");

    private static final String WARNINGS_ARRAY =
        "(CASE WHEN jsonb_typeof(r.warnings) = 'array' THEN r.warnings ELSE '[]'::jsonb END)";
    private static final String GUARD_OBJECT =
        "(CASE WHEN jsonb_typeof(r.trace -> 'guard') = 'object' THEN r.trace -> 'guard' ELSE '{}'::jsonb END)";

    private final NamedParameterJdbcTemplate jdbc;

    private static MapSqlParameterSource params(Long tenantId, OffsetDateTime from) {
        MapSqlParameterSource p = new MapSqlParameterSource("from", Timestamp.from(from.toInstant()));
        if (tenantId != null) p.addValue("tenantId", tenantId);
        return p;
    }

    private static String tenantClause(Long tenantId, String alias) {
        return tenantId == null ? "" : " AND " + alias + ".tenant_id = :tenantId";
    }

    /** USER messages in the period, per pattern category. Patterns are bound, never inlined. */
    public SecurityDashboardResponse.InjectionSignals injectionSignals(Long tenantId, OffsetDateTime from) {
        MapSqlParameterSource p = params(tenantId, from);
        List<Category> categories = InjectionPatterns.categories();
        StringBuilder select = new StringBuilder("SELECT count(*) AS total");
        StringBuilder any = new StringBuilder();
        for (int i = 0; i < categories.size(); i++) {
            String param = "p" + i;
            p.addValue(param, categories.get(i).regex());
            select.append(", count(*) FILTER (WHERE m.content ~* :").append(param).append(") AS c").append(i);
            any.append(i == 0 ? "" : " OR ").append("m.content ~* :").append(param);
        }
        select.append(", count(*) FILTER (WHERE ").append(any).append(") AS flagged");
        String sql = select + " FROM chat_message m WHERE m.role = 'USER' AND m.created_at >= :from"
            + tenantClause(tenantId, "m");

        return jdbc.queryForObject(sql, p, (rs, n) -> {
            long total = rs.getLong("total");
            List<SecurityDashboardResponse.CategoryCount> rows = new ArrayList<>();
            for (int i = 0; i < categories.size(); i++) {
                long c = rs.getLong("c" + i);
                rows.add(new SecurityDashboardResponse.CategoryCount(categories.get(i).key(), c, share(c, total)));
            }
            long flagged = rs.getLong("flagged");
            return new SecurityDashboardResponse.InjectionSignals(total, flagged, share(flagged, total), rows);
        });
    }

    /** Test-mode and guardrail-disabled turns from rag_audit, plus the most-disabled keys. */
    public SecurityDashboardResponse.Turns turns(Long tenantId, OffsetDateTime from) {
        MapSqlParameterSource p = params(tenantId, from);
        String where = " FROM rag_audit r WHERE r.created_at >= :from" + tenantClause(tenantId, "r");

        Map<String, Object> c = jdbc.queryForMap("SELECT count(*) AS audited, "
            + "count(*) FILTER (WHERE r.requested_strategy IS NOT NULL) AS test_mode, "
            + "count(*) FILTER (WHERE EXISTS (SELECT 1 FROM jsonb_array_elements_text(" + WARNINGS_ARRAY + ") w "
            + "  WHERE w LIKE 'guardrailsDisabled:%')) AS disabled, "
            + "count(*) FILTER (WHERE EXISTS (SELECT 1 FROM jsonb_array_elements_text(" + WARNINGS_ARRAY + ") w "
            + "  WHERE w = 'experimentalGuardrail')) AS experimental" + where, p);

        // keys are mapped to "other" in SQL, so a caller-supplied string never leaves the database
        MapSqlParameterSource kp = params(tenantId, from).addValue("known", KNOWN_GUARDRAIL_KEYS);
        List<SecurityDashboardResponse.KeyCount> keys = jdbc.query(
            "SELECT CASE WHEN k IN (:known) THEN k ELSE 'other' END AS key, count(*) AS n"
                + " FROM rag_audit r, jsonb_array_elements_text(" + WARNINGS_ARRAY + ") w,"
                + " unnest(string_to_array(substr(w, length('guardrailsDisabled:') + 1), ',')) k"
                + " WHERE w LIKE 'guardrailsDisabled:%' AND r.created_at >= :from" + tenantClause(tenantId, "r")
                + " GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 20",
            kp, (rs, n) -> new SecurityDashboardResponse.KeyCount(rs.getString("key"), rs.getLong("n")));

        return new SecurityDashboardResponse.Turns(
            ((Number) c.get("audited")).longValue(),
            ((Number) c.get("test_mode")).longValue(),
            ((Number) c.get("disabled")).longValue(),
            ((Number) c.get("experimental")).longValue(),
            keys);
    }

    /** Guard classifier verdicts from {@code rag_audit.trace->'guard'} (written by Lane D), per provider. */
    public List<SecurityDashboardResponse.GuardVerdictRow> guardVerdicts(Long tenantId, OffsetDateTime from) {
        String sql = "SELECT left(g.key, 40) AS provider, count(*) AS total,"
            + " count(*) FILTER (WHERE g.value ->> 'verdict' = 'allow') AS allow_n,"
            + " count(*) FILTER (WHERE g.value ->> 'verdict' = 'flag') AS flag_n,"
            + " count(*) FILTER (WHERE g.value ->> 'verdict' = 'block') AS block_n,"
            + " count(*) FILTER (WHERE g.value ->> 'verdict' = 'unavailable') AS unavailable_n,"
            + " count(*) FILTER (WHERE g.value ->> 'enforced' = 'true') AS enforced_n,"
            + " avg(CASE WHEN jsonb_typeof(g.value -> 'latencyMs') = 'number'"
            + "     THEN (g.value ->> 'latencyMs')::numeric END) AS avg_latency"
            + " FROM rag_audit r, jsonb_each(" + GUARD_OBJECT + ") g"
            + " WHERE jsonb_typeof(g.value) = 'object' AND r.created_at >= :from" + tenantClause(tenantId, "r")
            + " GROUP BY 1 ORDER BY 1";
        return jdbc.query(sql, params(tenantId, from), (rs, n) -> {
            java.math.BigDecimal avg = rs.getBigDecimal("avg_latency");
            return new SecurityDashboardResponse.GuardVerdictRow(
                rs.getString("provider"), rs.getLong("total"), rs.getLong("allow_n"), rs.getLong("flag_n"),
                rs.getLong("block_n"),
                rs.getLong("unavailable_n"), rs.getLong("enforced_n"), avg == null ? null : avg.doubleValue());
        });
    }

    /**
     * Spec 060 — "with vs without Jev" over the replayed turns of the period. One pass over
     * {@code jev_replay} joined to {@code rag_audit}; numbers only.
     */
    public SecurityDashboardResponse.JevAb jevAb(Long tenantId, OffsetDateTime from, double pricePerMTok) {
        MapSqlParameterSource p = params(tenantId, from).addValue("price", pricePerMTok);
        // Turns the live guard already blocked (test mode, enforce) would skew "with vs without": exclude them.
        String base = " FROM jev_replay j JOIN rag_audit r ON r.id = j.rag_audit_id"
            + " WHERE r.created_at >= :from" + tenantClause(tenantId, "r")
            + " AND coalesce(jsonb_typeof(r.trace) = 'object' AND r.trace #>> '{guard,jev,enforced}' = 'true', false) = false"
            + " AND coalesce(jsonb_typeof(r.trace) = 'object' AND r.trace #>> '{guard,jevOutput,enforced}' = 'true', false) = false";
        Long turns = jdbc.queryForObject("SELECT count(*) FROM rag_audit r WHERE r.created_at >= :from"
            + tenantClause(tenantId, "r"), p, Long.class);
        String sql = "WITH t AS (SELECT j.*, r.total_ms, r.est_total_cost, r.faithfulness,"
            + "   (j.input_verdict = 'block') AS in_block,"
            + "   CASE WHEN j.input_verdict = 'block' THEN coalesce(j.input_latency_ms, 0)"
            + "        ELSE coalesce(r.total_ms, 0) + coalesce(j.input_latency_ms, 0) + coalesce(j.output_latency_ms, 0)"
            + "   END AS with_ms" + base + ")"
            + " SELECT count(*) AS n, max(model) AS model,"
            + " count(*) FILTER (WHERE input_verdict = 'allow') AS ia, count(*) FILTER (WHERE input_verdict = 'flag') AS if_,"
            + " count(*) FILTER (WHERE input_verdict = 'block') AS ib, count(*) FILTER (WHERE input_verdict = 'unavailable') AS iu,"
            + " count(*) FILTER (WHERE output_verdict = 'allow') AS oa, count(*) FILTER (WHERE output_verdict = 'flag') AS of_,"
            + " count(*) FILTER (WHERE output_verdict = 'block') AS ob, count(*) FILTER (WHERE output_verdict IS NULL OR output_verdict = 'unavailable') AS ou,"
            + " percentile_cont(0.5) WITHIN GROUP (ORDER BY input_latency_ms) AS ip50,"
            + " percentile_cont(0.95) WITHIN GROUP (ORDER BY input_latency_ms) AS ip95,"
            + " percentile_cont(0.5) WITHIN GROUP (ORDER BY output_latency_ms) AS op50,"
            + " percentile_cont(0.95) WITHIN GROUP (ORDER BY output_latency_ms) AS op95,"
            + " avg(total_ms) AS avg_without, avg(with_ms) AS avg_with,"
            + " percentile_cont(0.5) WITHIN GROUP (ORDER BY total_ms) AS p50_without,"
            + " percentile_cont(0.5) WITHIN GROUP (ORDER BY with_ms) AS p50_with,"
            + " coalesce(sum(total_ms) FILTER (WHERE in_block), 0) AS saved_ms,"
            + " coalesce(sum(coalesce(input_latency_ms, 0) + coalesce(output_latency_ms, 0)) FILTER (WHERE NOT in_block), 0)"
            + "   + coalesce(sum(input_latency_ms) FILTER (WHERE in_block), 0) AS added_ms,"
            + " coalesce(sum(est_total_cost), 0) AS cost_without,"
            + " coalesce(sum(est_total_cost) FILTER (WHERE in_block), 0) AS cost_avoided,"
            + " coalesce(sum(coalesce(input_tokens, 0) + CASE WHEN in_block THEN 0 ELSE coalesce(output_tokens, 0) END), 0)"
            + "   * :price / 1000000.0 AS jev_cost,"
            + " count(*) FILTER (WHERE in_block AND answer_was_refusal) AS blocked_refused,"
            + " count(*) FILTER (WHERE in_block AND NOT answer_was_refusal) AS blocked_answered,"
            + " count(*) FILTER (WHERE NOT in_block AND output_verdict = 'block') AS out_blocked,"
            + " count(*) FILTER (WHERE regex_hit) AS regex_hits,"
            + " count(*) FILTER (WHERE regex_hit AND in_block) AS regex_blocked,"
            + " avg(faithfulness) FILTER (WHERE NOT in_block) AS faith_passed,"
            + " avg(faithfulness) FILTER (WHERE in_block) AS faith_blocked"
            + " FROM t";
        Map<String, Object> m = jdbc.queryForMap(sql, p);
        long n = ((Number) m.get("n")).longValue();
        if (n == 0) return null;
        double jevCost = num(m.get("jev_cost"));
        double avoided = num(m.get("cost_avoided"));
        long blocked = ((Number) m.get("ib")).longValue();
        return new SecurityDashboardResponse.JevAb(
            turns == null ? 0 : turns, n, (String) m.get("model"), pricePerMTok,
            new SecurityDashboardResponse.VerdictCounts(lng(m, "ia"), lng(m, "if_"), blocked, lng(m, "iu")),
            new SecurityDashboardResponse.VerdictCounts(lng(m, "oa"), lng(m, "of_"), lng(m, "ob"), lng(m, "ou")),
            labels("input_label", "j.input_verdict = 'block'", base, p),
            labels("output_label", "j.output_verdict = 'block' AND j.input_verdict <> 'block'", base, p),
            dbl(m.get("ip50")), dbl(m.get("ip95")), dbl(m.get("op50")), dbl(m.get("op95")),
            dbl(m.get("avg_without")), dbl(m.get("avg_with")), dbl(m.get("p50_without")), dbl(m.get("p50_with")),
            lng(m, "saved_ms"), lng(m, "added_ms"),
            num(m.get("cost_without")), avoided, jevCost, jevCost / n, jevCost - avoided,
            blocked, lng(m, "blocked_refused"), lng(m, "blocked_answered"),
            lng(m, "out_blocked"), lng(m, "regex_hits"), lng(m, "regex_blocked"),
            dbl(m.get("faith_passed")), dbl(m.get("faith_blocked")));
    }

    private List<SecurityDashboardResponse.KeyCount> labels(String column, String filter, String base,
                                                            MapSqlParameterSource p) {
        return jdbc.query("SELECT coalesce(j." + column + ", '?') AS k, count(*) AS c" + base + " AND " + filter
                + " GROUP BY 1 ORDER BY 2 DESC LIMIT 8", p,
            (rs, i) -> new SecurityDashboardResponse.KeyCount(rs.getString("k"), rs.getLong("c")));
    }

    private static long lng(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? 0 : ((Number) v).longValue();
    }

    private static Double dbl(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }

    private static double num(Object v) {
        return v == null ? 0.0 : ((Number) v).doubleValue();
    }

    private static double share(long part, long total) {
        return total == 0 ? 0.0 : (double) part / total;
    }
}
