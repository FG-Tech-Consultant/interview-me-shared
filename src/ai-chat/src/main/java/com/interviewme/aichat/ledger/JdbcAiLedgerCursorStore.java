package com.interviewme.aichat.ledger;

import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursor;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursorStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** The export cursor as one row of {@code ai_ledger_cursor} (changeset {@code 20261109...-create-ai-ledger-cursor}). */
@Component
@ConditionalOnProperty(prefix = AiLedgerExportProperties.PREFIX, name = "enabled", havingValue = "true")
public class JdbcAiLedgerCursorStore implements ExportCursorStore {

    /** The only export today; the table keys cursors by name. */
    static final String CURSOR_NAME = "llm-usage-event";

    private final JdbcTemplate jdbc;

    public JdbcAiLedgerCursorStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ExportCursor load() {
        return jdbc.query("SELECT last_created_at, last_id FROM ai_ledger_cursor WHERE name = ?",
                        (rs, i) -> new ExportCursor(rs.getObject("last_created_at", OffsetDateTime.class).toInstant(),
                                Long.toString(rs.getLong("last_id"))),
                        CURSOR_NAME)
                .stream().findFirst().orElse(ExportCursor.START);
    }

    @Override
    public void save(ExportCursor cursor) {
        jdbc.update("INSERT INTO ai_ledger_cursor (name, last_created_at, last_id, updated_at) "
                        + "VALUES (?, ?, ?, now()) ON CONFLICT (name) DO UPDATE "
                        + "SET last_created_at = EXCLUDED.last_created_at, last_id = EXCLUDED.last_id, updated_at = now()",
                CURSOR_NAME, OffsetDateTime.ofInstant(cursor.createdAt(), ZoneOffset.UTC),
                Long.parseLong(cursor.id()));
    }
}
