package com.interviewme.aidashboard.quality;

import com.interviewme.aidashboard.quality.QualityDashboardResponse.PromptScores;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.StrategyScores;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Spec 057 Lane B — quality aggregates over seeded rag_audit / chat_message rows.
 * Each test uses its own tenant, so rows written by other ITs never leak into the numbers.
 */
class AiDashboardQualityIntegrationTest extends AbstractIntegrationTest {

    @Autowired private AiDashboardQualityService service;
    @Autowired private AiDashboardQualityController controller;
    @Autowired private JdbcTemplate jdbc;

    private static long newTenant() {
        return 800_000L + (System.nanoTime() % 99_000L);
    }

    private void audit(long tenant, int minutesAgo, String requested, String resolved, String hash,
                       Double faith, Double rel, Integer claimsTotal, Integer claimsSupported) {
        jdbc.update("INSERT INTO rag_audit (tenant_id, profile_id, created_at, requested_strategy, resolved_path, "
                + "prompt_hash, faithfulness, relevance, claims_total, claims_supported, total_ms, fallback_used, unpriced) "
                + "VALUES (?, 1, now() - (? * interval '1 minute'), ?, ?, ?, ?, ?, ?, ?, 1000, false, false)",
            tenant, minutesAgo, requested, resolved, hash, faith, rel, claimsTotal, claimsSupported);
    }

    private void message(long tenant, String role, String status, String content) {
        jdbc.update("INSERT INTO chat_message (tenant_id, session_id, role, content, status, created_at) "
            + "VALUES (?, 1, ?, ?, ?, now() - interval '5 minutes')", tenant, role, content, status);
    }

    @Test
    void aggregatesCoverageScoresPromptHashesAndRefusals() {
        long tenant = newTenant();
        audit(tenant, 30, "HYBRID_GRAPH", "HYBRID_GRAPH", "aaa111", 0.5, 0.8, 4, 2);
        audit(tenant, 20, "HYBRID_GRAPH", "HYBRID_GRAPH", "aaa111", 1.0, 0.6, 2, 2);
        audit(tenant, 10, null, "SIMPLE", "bbb222", null, null, null, null);
        // outside a 7-day window
        audit(tenant, 60 * 24 * 10, "HYBRID_GRAPH", "HYBRID_GRAPH", "aaa111", 0.0, 0.0, 3, 0);

        message(tenant, "USER", "SENT", "uma pergunta qualquer");
        message(tenant, "ASSISTANT", "DELIVERED", "Ele trabalhou com Java por dez anos.");
        message(tenant, "ASSISTANT", "DELIVERED", "Isso NÃO CONSTA no perfil, mas posso falar da experiência dele.");
        message(tenant, "ASSISTANT", "DELIVERED", "Meu foco é a carreira do candidato.");
        message(tenant, "ASSISTANT", "FAILED", "I'm temporarily unable to respond right now — please try again in a moment.");

        QualityDashboardResponse r = service.quality(tenant, 7);

        assertThat(r.days()).isEqualTo(7);
        assertThat(r.scope()).isEqualTo("tenant");
        assertThat(r.generatedAt()).isNotNull();
        assertThat(r.estimates()).isNotEmpty();
        assertThat(r.empty()).isFalse();
        assertThat(r.emptyReason()).isNull();

        assertThat(r.coverage().turns()).isEqualTo(3);
        assertThat(r.coverage().judgedTurns()).isEqualTo(2);
        assertThat(r.coverage().judgedPct()).isCloseTo(2 / 3.0, within(1e-9));
        assertThat(r.coverage().judgeModels()).hasSize(1);
        assertThat(r.coverage().judgeModels().get(0).judgeModel()).isNull();
        assertThat(r.coverage().judgeModels().get(0).turns()).isEqualTo(2);

        assertThat(r.scores().faithfulness().avg()).isCloseTo(0.75, within(1e-9));
        assertThat(r.scores().faithfulness().n()).isEqualTo(2);
        assertThat(r.scores().faithfulness().p10()).isCloseTo(0.55, within(1e-9));
        assertThat(r.scores().relevance().avg()).isCloseTo(0.7, within(1e-9));
        assertThat(r.scores().groundedness().n()).isZero();
        assertThat(r.scores().groundedness().avg()).isNull();
        assertThat(r.scores().claimsSupportedRatio().avg()).isCloseTo(4 / 6.0, within(1e-9));

        assertThat(r.byStrategy()).extracting(StrategyScores::strategy).containsExactly("HYBRID_GRAPH", "SIMPLE");
        StrategyScores simple = r.byStrategy().get(1);
        assertThat(simple.turns()).isEqualTo(1);
        assertThat(simple.judgedTurns()).isZero();

        assertThat(r.byPromptHash()).extracting(PromptScores::promptHash).containsExactly("bbb222", "aaa111");
        PromptScores aaa = r.byPromptHash().get(1);
        assertThat(aaa.turns()).isEqualTo(2);
        assertThat(aaa.judgedTurns()).isEqualTo(2);
        assertThat(aaa.firstSeen()).isNotNull().isBefore(aaa.lastSeen());
        assertThat(aaa.scores().faithfulness().avg()).isCloseTo(0.75, within(1e-9));

        assertThat(r.refusals().assistantMessages()).isEqualTo(3);
        assertThat(r.refusals().refusals()).isEqualTo(2);
        assertThat(r.refusals().refusalRate()).isCloseTo(2 / 3.0, within(1e-9));
        assertThat(r.refusals().degraded()).isEqualTo(1);
        assertThat(r.refusals().markers()).isEqualTo(RefusalMarkers.MARKERS.size());
    }

    @Test
    void emptyStateIsExplicitWhenNothingWasJudged() {
        long tenant = newTenant();
        audit(tenant, 5, null, "HYBRID_GRAPH", "ccc333", null, null, null, null);

        QualityDashboardResponse r = service.quality(tenant, 30);

        assertThat(r.empty()).isTrue();
        assertThat(r.emptyReason()).isEqualTo(QualityDashboardResponse.EMPTY_NO_JUDGED_TURNS);
        assertThat(r.coverage().turns()).isEqualTo(1);
        assertThat(r.coverage().judgedTurns()).isZero();
        assertThat(r.coverage().judgeModels()).isEmpty();
        assertThat(r.scores().faithfulness().avg()).isNull();
        assertThat(r.scores().faithfulness().n()).isZero();
        assertThat(r.refusals().assistantMessages()).isZero();
        assertThat(r.refusals().refusalRate()).isNull();
        assertThat(r.estimates()).anyMatch(e -> e.contains("No judged turns"));
    }

    @Test
    void daysAreClampedAndCallerMustBeAdmin() {
        long tenant = newTenant();
        assertThat(service.quality(tenant, 0).days()).isEqualTo(1);
        assertThat(service.quality(tenant, 9999).days()).isEqualTo(365);

        assertThat(controller.quality(null, 30).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        User plain = new User();
        plain.setTenantId(tenant);
        plain.setRole("USER");
        assertThat(controller.quality(plain, 30).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        User admin = new User();
        admin.setTenantId(tenant);
        admin.setRole("ADMIN");
        assertThat(controller.quality(admin, 30).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
