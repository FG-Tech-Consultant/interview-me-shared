package com.interviewme.aidashboard.costs;

import com.interviewme.aidashboard.costs.CostsDashboardResponse.ModelRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.StageRow;
import com.interviewme.aidashboard.costs.CostsDashboardResponse.StrategyRow;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Spec 057 Lane A — the costs aggregate against a real Postgres (jsonb, percentile_cont).
 * Every row is seeded in a random tenant, so other tests' data never leaks into the numbers.
 */
class AiDashboardCostsIntegrationTest extends AbstractIntegrationTest {

    private static final BigDecimal EPS = new BigDecimal("0.0000001");

    /** Codex call with 800 stored input tokens and 0 output, calibrated per ai-ledger spec 007. */
    private static final BigDecimal CODEX_800 = new BigDecimal("0.0105528");

    @Autowired private AiDashboardCostsService service;
    @Autowired private AiDashboardCostsController controller;
    @Autowired private JdbcTemplate jdbc;

    private long tenant;
    private long otherTenant;

    @BeforeEach
    void seed() {
        tenant = 700_000L + (System.nanoTime() % 90_000L);
        otherTenant = tenant + 100_000L;
        long s1 = tenant * 10 + 1;
        long s2 = tenant * 10 + 2;

        // llm_usage_event — two Claude turns in one conversation, one Codex turn in another.
        usage(tenant, s1, 1, "claude", "claude-sonnet-5", "VISITOR_CHAT", 1000, 100, "0.0045", true, 1000, 1);
        usage(tenant, s1, 2, "claude", "claude-sonnet-5", "VISITOR_CHAT", 2000, 200, "0.009", true, 3000, 1);
        usage(tenant, s2, 1, "codex", "gpt-5.5", "VISITOR_CHAT", 800, 0, "0", false, 2000, 1);
        // Excluded: the RAGAS judge's own call, another tenant, and an event outside the window.
        usage(tenant, s1, 1, "claude", "claude-sonnet-5", "RAGAS_EVAL", 5000, 500, "1.0", true, 100, 1);
        usage(otherTenant, s1 + 5, 1, "claude", "claude-sonnet-5", "VISITOR_CHAT", 1, 1, "5.0", true, 1, 1);
        usage(tenant, s1 + 7, 1, "claude", "claude-sonnet-5", "VISITOR_CHAT", 1, 1, "7.0", true, 1, 40 * 24 * 60);

        // rag_audit — HYBRID_GRAPH x2 (requested), VECTOR via resolved_path, VECTOR on Codex.
        audit(tenant, "HYBRID_GRAPH", "HYBRID_GRAPH", 1000, "claude", 1000, 100, "0.02",
            "{\"stageLatencies\":{\"vector\":100,\"llmAnswer\":900}}");
        audit(tenant, "HYBRID_GRAPH", "VECTOR", 3000, "claude", 3000, 300, "0.04",
            "{\"stageLatencies\":{\"vector\":300,\"llmAnswer\":2700}}");
        // 0.01, not 0.001: the Hibernate-generated test schema maps rag_audit.est_total_cost to numeric(38,2).
        audit(tenant, null, "VECTOR", 500, "claude", 100, 10, "0.01",
            "{\"stageLatencies\":{\"vector\":50,\"llmAnswer\":450}}");
        audit(tenant, "VECTOR", "VECTOR", 2000, "codex", 800, 0, null,
            "{\"stageLatencies\":{\"vector\":50,\"llmAnswer\":1950}}");
        audit(tenant, "VECTOR", "VECTOR", 100, "claude", 10, 1, "0.0", null);  // no trace: no stage rows
        audit(otherTenant, "GRAPH", "GRAPH", 99_999, "claude", 1, 1, "9.0",
            "{\"stageLatencies\":{\"graph\":99999}}");
    }

    @Test
    void totalsCountAnsweredTurnsAndIncludeTheCodexEstimate() {
        CostsDashboardResponse r = service.costs(tenant, 30);

        assertThat(r.scope()).isEqualTo("tenant");
        assertThat(r.days()).isEqualTo(30);
        assertThat(r.generatedAt()).isNotNull();

        var t = r.totals();
        assertThat(t.messages()).isEqualTo(3);
        assertThat(t.conversations()).isEqualTo(2);
        BigDecimal expectedTotal = new BigDecimal("0.0135").add(CODEX_800);
        assertThat(t.totalCostUsd()).isCloseTo(expectedTotal, within(EPS));
        assertThat(t.avgCostPerConversation())
            .isCloseTo(expectedTotal.divide(BigDecimal.valueOf(2)), within(EPS));
        assertThat(t.avgMessagesPerConversation()).isCloseTo(1.5, within(1e-9));
        assertThat(t.avgInputTokens()).isCloseTo((1000 + 2000 + 800 + 15_100) / 3.0, within(1e-6));
        assertThat(t.avgOutputTokens()).isCloseTo((100 + 200 + 210) / 3.0, within(1e-6));
        assertThat(t.avgLatencyMs()).isCloseTo(2000.0, within(1e-6));
    }

    @Test
    void codexIsPricedByCalibrationAndFlaggedEstimated() {
        CostsDashboardResponse r = service.costs(tenant, 30);

        Map<String, ModelRow> byModel = r.byModel().stream()
            .collect(Collectors.toMap(ModelRow::provider, Function.identity()));
        ModelRow codex = byModel.get("codex");
        assertThat(codex.estimated()).isTrue();
        assertThat(codex.costUsd()).isCloseTo(CODEX_800, within(EPS));
        assertThat(codex.inputTokens()).isEqualTo(800 + 15_100);
        assertThat(codex.outputTokens()).isEqualTo(210);
        assertThat(codex.calls()).isEqualTo(1);

        ModelRow claude = byModel.get("claude");
        assertThat(claude.estimated()).isFalse();
        assertThat(claude.calls()).isEqualTo(2);
        assertThat(claude.costUsd()).isCloseTo(new BigDecimal("0.0135"), within(EPS));

        assertThat(r.estimates()).anyMatch(s -> s.toLowerCase().contains("codex"));
        assertThat(r.estimates()).anyMatch(s -> s.toLowerCase().contains("per-stage cost"));
    }

    @Test
    void strategiesAreSortedByCostWithShareAndLatency() {
        CostsDashboardResponse r = service.costs(tenant, 30);

        assertThat(r.byStrategy()).extracting(StrategyRow::strategy)
            .containsExactly("HYBRID_GRAPH", "VECTOR");

        StrategyRow hybrid = r.byStrategy().get(0);
        assertThat(hybrid.turns()).isEqualTo(2);
        assertThat(hybrid.sharePct()).isCloseTo(40.0, within(1e-9));
        assertThat(hybrid.avgCostUsd()).isCloseTo(new BigDecimal("0.03"), within(EPS));
        assertThat(hybrid.avgTotalMs()).isCloseTo(2000.0, within(1e-9));
        assertThat(hybrid.p90TotalMs()).isCloseTo(2800.0, within(1e-9));
        assertThat(hybrid.avgInputTokens()).isCloseTo(2000.0, within(1e-9));

        StrategyRow vector = r.byStrategy().get(1);
        assertThat(vector.turns()).isEqualTo(3);
        assertThat(vector.sharePct()).isCloseTo(60.0, within(1e-9));
        assertThat(vector.avgCostUsd())
            .isCloseTo(new BigDecimal("0.01").add(CODEX_800).divide(BigDecimal.valueOf(3), 10,
                java.math.RoundingMode.HALF_UP), within(EPS));
    }

    @Test
    void stagesAggregateTheJsonbLatencies() {
        CostsDashboardResponse r = service.costs(tenant, 30);

        assertThat(r.byStage()).extracting(StageRow::stage).containsExactly("llmAnswer", "vector");
        StageRow llm = r.byStage().get(0);
        assertThat(llm.samples()).isEqualTo(4);
        assertThat(llm.avgMs()).isCloseTo(1500.0, within(1e-9));
        assertThat(llm.p50Ms()).isCloseTo(1425.0, within(1e-9));
        assertThat(llm.sharePct()).isCloseTo(6000.0 / 6500.0 * 100.0, within(1e-6));
        assertThat(llm.costUsd()).isNull();

        StageRow vector = r.byStage().get(1);
        assertThat(vector.samples()).isEqualTo(4);
        assertThat(vector.avgMs()).isCloseTo(125.0, within(1e-9));
    }

    @Test
    void dailySeriesCoversTheWindowAndAddsUpToTheTotals() {
        CostsDashboardResponse r = service.costs(tenant, 7);

        assertThat(r.daily()).hasSizeGreaterThanOrEqualTo(7);
        assertThat(r.daily().stream().mapToLong(CostsDashboardResponse.DailyRow::messages).sum()).isEqualTo(3);
        BigDecimal dailyCost = r.daily().stream().map(CostsDashboardResponse.DailyRow::costUsd)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(dailyCost).isCloseTo(r.totals().totalCostUsd(), within(EPS));
    }

    @Test
    void daysAreClampedAndTheOldEventShowsUpOnlyInALongerWindow() {
        assertThat(service.costs(tenant, 0).days()).isEqualTo(1);
        assertThat(service.costs(tenant, 9999).days()).isEqualTo(365);
        assertThat(service.costs(tenant, 90).totals().messages()).isEqualTo(4);
    }

    @Test
    void controllerRejectsAnonymousAndNonAdmin() {
        User visitor = new User();
        visitor.setTenantId(tenant);
        visitor.setRole("USER");
        assertThat(controller.costs(null, 30).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.costs(visitor, 30).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        User admin = new User();
        admin.setTenantId(tenant);
        admin.setRole("ADMIN");
        var ok = controller.costs(admin, 30);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody().scope()).isEqualTo("tenant");
    }

    // ------------------------------------------------------------------

    private void usage(long tenantId, long session, int turn, String provider, String model, String kind,
                       int in, int out, String cost, boolean priced, int latencyMs, int minutesAgo) {
        jdbc.update("""
                INSERT INTO llm_usage_event (tenant_id, source, provider, model, request_kind,
                    input_tokens, output_tokens, total_tokens, latency_ms, chat_session_id, session_kind,
                    turn_index, est_input_cost, est_output_cost, est_total_cost, priced, created_at)
                VALUES (?, 'PLATFORM_PROXY', ?, ?, ?, ?, ?, ?, ?, ?, 'PUBLIC', ?, 0, 0, ?, ?,
                        now() - (? * interval '1 minute'))
                """,
            tenantId, provider, model, kind, in, out, in + out, latencyMs, session, turn,
            new BigDecimal(cost), priced, minutesAgo);
    }

    private void audit(long tenantId, String requested, String resolved, int totalMs, String provider,
                       int in, int out, String cost, String traceJson) {
        jdbc.update("""
                INSERT INTO rag_audit (tenant_id, profile_id, created_at, requested_strategy, resolved_path,
                    total_ms, provider, model, input_tokens, output_tokens, est_total_cost,
                    fallback_used, unpriced, trace)
                VALUES (?, 1, now() - interval '5 minutes', ?, ?, ?, ?, 'm', ?, ?, ?, false, false, ?::jsonb)
                """,
            tenantId, requested, resolved, totalMs, provider, in, out,
            cost == null ? null : new BigDecimal(cost), traceJson);
    }
}
