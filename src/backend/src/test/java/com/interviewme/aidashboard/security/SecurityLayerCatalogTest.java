package com.interviewme.aidashboard.security;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.ratelimit.RateLimitConfigProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityLayerCatalogTest {

    private static SecurityLayerCatalog catalog(boolean publicTestMode) {
        return new SecurityLayerCatalog(new AiProperties(), new RateLimitConfigProperties(),
            new BillingProperties(), publicTestMode);
    }

    private static SecurityDashboardResponse.Layer layer(List<SecurityDashboardResponse.Layer> layers, String key) {
        return layers.stream().filter(l -> l.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void publicTestModeIsShownAsAnOpenRisk() {
        SecurityLayerCatalog c = catalog(true);

        assertThat(c.publicTestMode()).isTrue();
        assertThat(layer(c.layers(false), SecurityLayerCatalog.OPERATOR_GATE).status()).isEqualTo("RISK");
        assertThat(c.risks()).extracting(SecurityDashboardResponse.Risk::key).contains("publicTestMode");
        SecurityDashboardResponse.Risk risk = c.risks().stream()
            .filter(r -> r.key().equals("publicTestMode")).findFirst().orElseThrow();
        assertThat(risk.severity()).isEqualTo("HIGH");
        assertThat(risk.layerKey()).isEqualTo(SecurityLayerCatalog.OPERATOR_GATE);
    }

    @Test
    void closedTestModeIsOnAndCarriesNoRisk() {
        SecurityLayerCatalog c = catalog(false);

        assertThat(layer(c.layers(false), SecurityLayerCatalog.OPERATOR_GATE).status()).isEqualTo("ON");
        assertThat(c.risks()).extracting(SecurityDashboardResponse.Risk::key).doesNotContain("publicTestMode");
    }

    @Test
    void everyLayerMapsToAtLeastOneOwaspLlmEntry() {
        List<SecurityDashboardResponse.Layer> layers = catalog(false).layers(false);

        assertThat(layers).extracting(SecurityDashboardResponse.Layer::key).contains(
            "consentGate", "promptGuardrails", SecurityLayerCatalog.OPERATOR_GATE, "sessionRateLimit",
            "ipRateLimit", "freeTierQuota", "sessionTokenCap", "retentionPurge", "forgetMe",
            "plainTextRendering", SecurityLayerCatalog.GUARD_CLASSIFIER);
        assertThat(layers).allSatisfy(l -> {
            assertThat(l.owasp()).isNotEmpty();
            assertThat(l.owasp()).allMatch(o -> o.matches("LLM(0[1-9]|10)"));
        });
    }

    @Test
    void configValuesFlowIntoTheLayerParams() {
        AiProperties ai = new AiProperties();
        ai.getChat().setRateLimitPerMinute(7);
        ai.getAudit().setRetentionDays(0);
        RateLimitConfigProperties rl = new RateLimitConfigProperties();
        rl.setEnabled(false);
        BillingProperties billing = new BillingProperties();
        billing.getUnlimitedTenants().add(1L);

        List<SecurityDashboardResponse.Layer> layers =
            new SecurityLayerCatalog(ai, rl, billing, false).layers(false);

        assertThat(layer(layers, "sessionRateLimit").params()).containsEntry("perMinute", 7);
        assertThat(layer(layers, "ipRateLimit").status()).isEqualTo("OFF");
        assertThat(layer(layers, "retentionPurge").status()).isEqualTo("OFF");
        assertThat(layer(layers, "freeTierQuota").status()).isEqualTo("PARTIAL");
        assertThat(layer(layers, "freeTierQuota").params()).containsEntry("unlimitedTenants", 1);
        // the per-session token cap exists but the profile chat does not call it (research 2026-11-02)
        assertThat(layer(layers, "sessionTokenCap").status()).isEqualTo("PARTIAL");
    }

    @Test
    void guardClassifierIsPlannedUntilVerdictsAppear() {
        SecurityLayerCatalog c = catalog(false);

        assertThat(layer(c.layers(false), SecurityLayerCatalog.GUARD_CLASSIFIER).status()).isEqualTo("PLANNED");
        assertThat(layer(c.layers(true), SecurityLayerCatalog.GUARD_CLASSIFIER).status()).isEqualTo("OBSERVER");
    }
}
