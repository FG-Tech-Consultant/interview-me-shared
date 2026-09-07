package com.interviewme.aichat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Wave 39 — BYOK monthly token cap configuration. Maps to
 * {@code app.byok.monthly-token-cap} (env override
 * {@code IM_BYOK_MONTHLY_CAP}). Defaults to 1,000,000 tokens / user / month.
 *
 * <p>The cap is enforced in {@code ByokAwareLlmRouter} BEFORE the BYOK
 * provider is invoked, by SUM-ing {@code llm_usage_event.total_tokens}
 * for the user with {@code source='BYOK'} and {@code created_at >= start_of_month}.
 */
@Component
@ConfigurationProperties(prefix = "app.byok")
@Data
public class ByokBudgetProperties {

    /**
     * Per-user monthly token cap for BYOK calls. Resets implicitly via the
     * date_trunc('month', NOW()) filter — no scheduler needed.
     */
    private long monthlyTokenCap = 1_000_000L;
}
