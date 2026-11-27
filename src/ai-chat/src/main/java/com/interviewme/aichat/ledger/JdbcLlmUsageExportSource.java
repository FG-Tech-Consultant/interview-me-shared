package com.interviewme.aichat.ledger;

import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursor;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Keyset read of {@code llm_usage_event} for the ledger export. Plain JDBC on purpose: the scheduler has no request
 * and no tenant, the read must see every tenant, and a native statement cannot be caught by the Hibernate tenant
 * filter by accident. The statement selects an explicit column list that leaves out {@code prompt_hash} and
 * {@code chat_session_id}; it is backed by {@code idx_llm_usage_event_created_id (created_at, id)}.
 */
@Component
@ConditionalOnProperty(prefix = AiLedgerExportProperties.PREFIX, name = "enabled", havingValue = "true")
public class JdbcLlmUsageExportSource implements ExportSource<LlmUsageExportRow> {

    static final String SQL = "SELECT id, created_at, tenant_id, user_id, source, provider, model, request_kind, "
            + "input_tokens, output_tokens, latency_ms, session_kind, turn_index, priced, "
            + "est_input_cost, est_output_cost, est_total_cost, pricing_model "
            + "FROM llm_usage_event "
            + "WHERE created_at < ? AND (created_at, id) > (?::timestamptz, ?::bigint) "
            + "ORDER BY created_at, id LIMIT ?";

    private static final RowMapper<LlmUsageExportRow> ROW = (rs, i) -> new LlmUsageExportRow(
            rs.getLong("id"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getLong("tenant_id"),
            rs.getObject("user_id", Long.class),
            rs.getString("source"),
            rs.getString("provider"),
            rs.getString("model"),
            rs.getString("request_kind"),
            rs.getInt("input_tokens"),
            rs.getInt("output_tokens"),
            rs.getObject("latency_ms", Integer.class),
            rs.getString("session_kind"),
            rs.getObject("turn_index", Integer.class),
            rs.getBoolean("priced"),
            rs.getBigDecimal("est_input_cost"),
            rs.getBigDecimal("est_output_cost"),
            rs.getBigDecimal("est_total_cost"),
            rs.getString("pricing_model"));

    private final JdbcTemplate jdbc;

    public JdbcLlmUsageExportSource(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<LlmUsageExportRow> after(ExportCursor cursor, Instant settledBefore, int limit) {
        long afterId = cursor.id().isEmpty() ? Long.MIN_VALUE : Long.parseLong(cursor.id());
        return jdbc.query(SQL, ROW, utc(settledBefore), utc(cursor.createdAt()), afterId, limit);
    }

    @Override
    public ExportCursor cursorOf(LlmUsageExportRow row) {
        return new ExportCursor(row.createdAt(), Long.toString(row.id()));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
