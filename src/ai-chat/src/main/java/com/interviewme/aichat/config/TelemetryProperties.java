package com.interviewme.aichat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Spec 049 — LLM telemetry dashboard configuration ({@code app.telemetry.*}).
 */
@Component
@ConfigurationProperties(prefix = "app.telemetry")
@Data
public class TelemetryProperties {

    /**
     * Tenant whose admins may request platform-wide scope (all tenants) instead of
     * being restricted to their own. Everyone else is silently downgraded to tenant
     * scope, with the effective scope echoed in the response.
     *
     * <p>Defaults to 999999 — the seeded "Admin" tenant that owns the platform.
     * Do NOT set this to 1: tenant 1 is a real customer (Sigma Software Group), and
     * granting it platform scope would expose every other tenant's consumption.
     */
    private Long platformTenantId = 999999L;

    /** Default look-back window when the caller does not pass {@code days}. */
    private int defaultDays = 30;

    /** Hard upper bound on {@code days}, so one request cannot scan the whole table. */
    private int maxDays = 365;

    /** Rows per batch in the historical cost backfill. */
    private int backfillBatchSize = 500;

    /** Safety stop for a single backfill invocation. */
    private int backfillMaxRows = 200_000;
}
