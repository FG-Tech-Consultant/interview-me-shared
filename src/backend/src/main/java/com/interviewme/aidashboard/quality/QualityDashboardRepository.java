package com.interviewme.aidashboard.quality;

import com.interviewme.aidashboard.quality.QualityDashboardResponse.Metric;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.MetricSet;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 057 Lane B — read-only aggregates over {@code rag_audit} and {@code chat_message}.
 *
 * <p>Plain JDBC on purpose: every query returns numbers, labels and timestamps, never a text
 * column, and reading {@code timestamptz} as {@link OffsetDateTime} directly sidesteps the
 * Spring Data native-projection trap (Instant → OffsetDateTime, fixed for RagAuditService in a87b9b6).
 *
 * <p>A {@code null} tenant means platform scope (all tenants).
 */
@Repository
public class QualityDashboardRepository {

    /** A turn counts as judged when the judge wrote any of its outputs. */
    static final String JUDGED = "(faithfulness IS NOT NULL OR relevance IS NOT NULL OR groundedness IS NOT NULL "
        + "OR context_precision IS NOT NULL OR context_recall IS NOT NULL OR claims_total IS NOT NULL)";

    static final String STRATEGY = "COALESCE(requested_strategy, resolved_path, 'UNKNOWN')";

    private static final String METRICS = """
        COUNT(*) AS turns,
        COUNT(*) FILTER (WHERE %s) AS judged,
        AVG(faithfulness) AS faith_avg,
        percentile_cont(0.1) WITHIN GROUP (ORDER BY faithfulness) AS faith_p10,
        COUNT(faithfulness) AS faith_n,
        AVG(relevance) AS rel_avg,
        percentile_cont(0.1) WITHIN GROUP (ORDER BY relevance) AS rel_p10,
        COUNT(relevance) AS rel_n,
        AVG(groundedness) AS gr_avg,
        percentile_cont(0.1) WITHIN GROUP (ORDER BY groundedness) AS gr_p10,
        COUNT(groundedness) AS gr_n,
        AVG(context_precision) AS cp_avg,
        percentile_cont(0.1) WITHIN GROUP (ORDER BY context_precision) AS cp_p10,
        COUNT(context_precision) AS cp_n,
        AVG(context_recall) AS cr_avg,
        percentile_cont(0.1) WITHIN GROUP (ORDER BY context_recall) AS cr_p10,
        COUNT(context_recall) AS cr_n,
        SUM(claims_supported) FILTER (WHERE claims_total > 0) AS claims_sup,
        SUM(claims_total) FILTER (WHERE claims_total > 0) AS claims_tot,
        COUNT(*) FILTER (WHERE claims_total > 0) AS claims_n
        """.formatted(JUDGED);

    private final NamedParameterJdbcTemplate jdbc;

    public QualityDashboardRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Bucket(String key, long turns, long judged, MetricSet scores,
                         OffsetDateTime firstSeen, OffsetDateTime lastSeen) {}

    public record JudgeModelRow(String judgeModel, long turns) {}

    public record RefusalRow(long delivered, long refused, long degraded) {}

    public Bucket overall(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        String sql = "SELECT NULL AS k, " + METRICS + ", MIN(created_at) AS first_seen, MAX(created_at) AS last_seen "
            + "FROM rag_audit WHERE " + window(tenantId);
        return jdbc.queryForObject(sql, params(tenantId, from, to), (rs, i) -> bucket(rs));
    }

    public List<Bucket> byStrategy(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        String sql = "SELECT " + STRATEGY + " AS k, " + METRICS
            + ", MIN(created_at) AS first_seen, MAX(created_at) AS last_seen "
            + "FROM rag_audit WHERE " + window(tenantId)
            + " GROUP BY " + STRATEGY + " ORDER BY judged DESC, turns DESC";
        return jdbc.query(sql, params(tenantId, from, to), (rs, i) -> bucket(rs));
    }

    /** NULL prompt_hash rows are excluded, like RagAuditRepository: an unknown mix of revisions is not a revision. */
    public List<Bucket> byPromptHash(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        String sql = "SELECT prompt_hash AS k, " + METRICS
            + ", MIN(created_at) AS first_seen, MAX(created_at) AS last_seen "
            + "FROM rag_audit WHERE " + window(tenantId) + " AND prompt_hash IS NOT NULL"
            + " GROUP BY prompt_hash ORDER BY MAX(created_at) DESC LIMIT 50";
        return jdbc.query(sql, params(tenantId, from, to), (rs, i) -> bucket(rs));
    }

    public List<JudgeModelRow> judgeModels(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        String sql = "SELECT judge_model, COUNT(*) AS n FROM rag_audit WHERE " + window(tenantId)
            + " AND " + JUDGED + " GROUP BY judge_model ORDER BY n DESC";
        return jdbc.query(sql, params(tenantId, from, to),
            (rs, i) -> new JudgeModelRow(rs.getString("judge_model"), rs.getLong("n")));
    }

    /**
     * Counts only — {@code content} is matched inside the database and never selected.
     * Markers are bound as parameters ({@code ARRAY[:markers]} expands to one placeholder each).
     */
    public RefusalRow refusals(Long tenantId, OffsetDateTime from, OffsetDateTime to, List<String> markers) {
        List<String> patterns = new ArrayList<>(markers.size());
        for (String m : markers) {
            patterns.add("%" + m + "%");
        }
        String sql = """
            SELECT COUNT(*) FILTER (WHERE status <> 'FAILED') AS delivered,
                   COUNT(*) FILTER (WHERE status <> 'FAILED' AND lower(content) LIKE ANY (ARRAY[:patterns])) AS refused,
                   COUNT(*) FILTER (WHERE status = 'FAILED') AS degraded
            FROM chat_message
            WHERE role = 'ASSISTANT' AND """ + " " + window(tenantId);
        MapSqlParameterSource p = params(tenantId, from, to).addValue("patterns", patterns);
        return jdbc.queryForObject(sql, p,
            (rs, i) -> new RefusalRow(rs.getLong("delivered"), rs.getLong("refused"), rs.getLong("degraded")));
    }

    private static String window(Long tenantId) {
        return "created_at >= :from AND created_at < :to" + (tenantId == null ? "" : " AND tenant_id = :tenantId");
    }

    private static MapSqlParameterSource params(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("from", from).addValue("to", to);
        if (tenantId != null) {
            p.addValue("tenantId", tenantId);
        }
        return p;
    }

    private static Bucket bucket(ResultSet rs) throws SQLException {
        long claimsTot = rs.getLong("claims_tot");
        Double claimsRatio = claimsTot > 0 ? rs.getLong("claims_sup") / (double) claimsTot : null;
        MetricSet scores = new MetricSet(
            metric(rs, "faith"), metric(rs, "rel"), metric(rs, "gr"),
            metric(rs, "cp"), metric(rs, "cr"),
            new Metric(claimsRatio, null, rs.getLong("claims_n")));
        return new Bucket(rs.getString("k"), rs.getLong("turns"), rs.getLong("judged"), scores,
            rs.getObject("first_seen", OffsetDateTime.class), rs.getObject("last_seen", OffsetDateTime.class));
    }

    private static Metric metric(ResultSet rs, String prefix) throws SQLException {
        return new Metric(nullableDouble(rs, prefix + "_avg"), nullableDouble(rs, prefix + "_p10"), rs.getLong(prefix + "_n"));
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }
}
