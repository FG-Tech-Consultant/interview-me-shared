package com.interviewme.aidashboard.security;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.ratelimit.RateLimitConfigProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 057 Lane C — the defence-in-depth layers of the public chat, each mapped to the OWASP
 * Top 10 for LLM Applications (2025) entries it addresses, with its status read from the live
 * configuration where the configuration decides it.
 *
 * <p>Statuses that are not config-driven are facts of the code base, documented here so the
 * tab does not overclaim: the per-session token cap exists but {@code ChatService} (profile
 * chat) does not call it, and the rag_audit purge does not cover {@code chat_message} /
 * {@code visitor_chat_log} (research 2026-11-02, {@code docs/research/2026-11-02-im-facts.md} §5).
 * Re-check those two when the code changes.
 */
@Component
public class SecurityLayerCatalog {

    public static final String OPERATOR_GATE = "operatorGate";
    public static final String GUARD_CLASSIFIER = "guardClassifier";

    /** Spec 045 toggleable prompt blocks (frontend {@code GUARDRAIL_KEYS}). */
    private static final int TOGGLEABLE_PROMPT_BLOCKS = 13;

    private final AiProperties ai;
    private final RateLimitConfigProperties rateLimit;
    private final BillingProperties billing;
    private final boolean publicTestMode;

    public SecurityLayerCatalog(AiProperties ai, RateLimitConfigProperties rateLimit, BillingProperties billing,
                                // same key ChatOperatorGate reads (driven by INTERVIEWME_CHAT_PUBLIC_TEST_MODE)
                                @Value("${interviewme.chat.public-test-mode:false}") boolean publicTestMode) {
        this.ai = ai;
        this.rateLimit = rateLimit;
        this.billing = billing;
        this.publicTestMode = publicTestMode;
    }

    public boolean publicTestMode() {
        return publicTestMode;
    }

    /** @param guardObserved true when guard verdicts exist in the period (the classifier is running) */
    public List<SecurityDashboardResponse.Layer> layers(boolean guardObserved) {
        List<SecurityDashboardResponse.Layer> out = new ArrayList<>();

        out.add(layer("consentGate", "ON", List.of("LLM02"), "039/040",
            Map.of("httpStatusWithoutConsent", 428)));

        out.add(layer("promptGuardrails", "ON", List.of("LLM01", "LLM07", "LLM09"), "045/052/054",
            Map.of("toggleableBlocks", TOGGLEABLE_PROMPT_BLOCKS, "sandwichReminder", true)));

        out.add(layer(OPERATOR_GATE, publicTestMode ? "RISK" : "ON", List.of("LLM01", "LLM10"), "055",
            Map.of("publicTestMode", publicTestMode)));

        out.add(layer("sessionRateLimit", "ON", List.of("LLM10"), "—",
            Map.of("perMinute", ai.getChat().getRateLimitPerMinute())));

        out.add(layer("ipRateLimit", rateLimit.isEnabled() ? "ON" : "OFF", List.of("LLM10"), "020",
            Map.of("anonymousPerMinute", rateLimit.getChatTokensPerMinute(),
                "authenticatedPerMinute", rateLimit.getChatTokensPerMinuteAuthed())));

        int unlimited = billing.getUnlimitedTenants() == null ? 0 : billing.getUnlimitedTenants().size();
        out.add(layer("freeTierQuota", unlimited > 0 ? "PARTIAL" : "ON", List.of("LLM10"), "048",
            Map.of("messagesPerMonth", billing.getFreeTier().getChatMessagesPerMonth(), "unlimitedTenants", unlimited)));

        out.add(layer("sessionTokenCap", "PARTIAL", List.of("LLM10"), "020",
            Map.of("tokens", ai.getChat().getSessionTokenCap(),
                "windowHours", ai.getChat().getSessionTokenWindowHours(),
                "coveredChats", "jobFit,application")));

        int retention = ai.getAudit().getRetentionDays();
        out.add(layer("retentionPurge", retention > 0 ? "PARTIAL" : "OFF", List.of("LLM02"), "050",
            Map.of("ragAuditDays", retention, "notPurged", "chat_message,visitor_chat_log")));

        out.add(layer("forgetMe", "ON", List.of("LLM02"), "039/050", Map.of()));

        out.add(layer("plainTextRendering", "ON", List.of("LLM05"), "—", Map.of()));

        out.add(layer(GUARD_CLASSIFIER, guardObserved ? "OBSERVER" : "PLANNED", List.of("LLM01", "LLM07"),
            "055/057", Map.of("providers", "jev,promptGuard2,laya")));

        return out;
    }

    public List<SecurityDashboardResponse.Risk> risks() {
        List<SecurityDashboardResponse.Risk> out = new ArrayList<>();
        if (publicTestMode) {
            out.add(new SecurityDashboardResponse.Risk("publicTestMode", "HIGH", OPERATOR_GATE));
        }
        if (!rateLimit.isEnabled()) {
            out.add(new SecurityDashboardResponse.Risk("ipRateLimitOff", "HIGH", "ipRateLimit"));
        }
        out.add(new SecurityDashboardResponse.Risk("tokenCapNotOnProfileChat", "MEDIUM", "sessionTokenCap"));
        if (billing.getUnlimitedTenants() != null && !billing.getUnlimitedTenants().isEmpty()) {
            out.add(new SecurityDashboardResponse.Risk("unlimitedTenants", "MEDIUM", "freeTierQuota"));
        }
        return out;
    }

    private static SecurityDashboardResponse.Layer layer(String key, String status, List<String> owasp,
                                                         String specs, Map<String, Object> params) {
        return new SecurityDashboardResponse.Layer(key, status, owasp, specs, new LinkedHashMap<>(params));
    }
}
