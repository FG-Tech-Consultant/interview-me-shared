package com.interviewme.billing.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
@ConfigurationProperties(prefix = "billing")
@Data
public class BillingProperties {

    private Map<String, Integer> costs = new HashMap<>();
    private FreeTierConfig freeTier = new FreeTierConfig();
    private RetryConfig retry = new RetryConfig();

    /**
     * Spec 048 — tenants exempt from credit limits (unlimited plan). Their free
     * tier never exhausts, so the coin-spend path is never reached for
     * free-tier-gated features. Configure via BILLING_UNLIMITED_TENANTS (CSV of
     * tenant ids).
     */
    private List<Long> unlimitedTenants = new ArrayList<>();

    public boolean isUnlimited(Long tenantId) {
        return tenantId != null && unlimitedTenants.contains(tenantId);
    }

    @Data
    public static class FreeTierConfig {
        private int chatMessagesPerMonth = 50;
        private int linkedinDraftsPerMonth = 10;
    }

    @Data
    public static class RetryConfig {
        private int maxAttempts = 3;
        private int backoffMs = 100;
    }
}
