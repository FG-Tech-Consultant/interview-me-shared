package com.interviewme.integration;

import com.interviewme.service.RagAuditService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression for the 500 on GET /api/chat/rag-audit/stats: the per-prompt-hash aggregate is a
 * native query over timestamptz, which Hibernate 6.6 returns as Instant; projecting it straight
 * to OffsetDateTime failed with "Cannot project java.time.Instant to java.time.OffsetDateTime".
 */
class RagAuditStatsIntegrationTest extends AbstractIntegrationTest {

    @Autowired private RagAuditService ragAuditService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void statsWithPromptHashRowsReturnFirstAndLastSeen() {
        long tenantId = 900_000L + (System.nanoTime() % 100_000L);
        String insert = "INSERT INTO rag_audit (tenant_id, profile_id, created_at, requested_strategy, "
                + "resolved_path, prompt_hash, total_ms, fallback_used, unpriced) VALUES (?, 1, now() - (? * interval '1 minute'), "
                + "'HYBRID_GRAPH', 'HYBRID_GRAPH', 'abc123def456', 1000, false, false)";
        jdbc.update(insert, tenantId, 10);
        jdbc.update(insert, tenantId, 1);

        var stats = ragAuditService.getStats(tenantId, OffsetDateTime.now().minusDays(1), OffsetDateTime.now());

        assertThat(stats.perPromptHash()).hasSize(1);
        var row = stats.perPromptHash().get(0);
        assertThat(row.count()).isEqualTo(2);
        assertThat(row.firstSeen()).isNotNull().isBefore(row.lastSeen());
    }
}
