package com.interviewme.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — daily retention purge for
 * {@code oauth2_audit_log}.
 *
 * <p>Runs at 04:00 UTC (off-peak), deletes rows older than
 * {@code interviewme.audit.retention-days} (default 90). Phase 1 uses a
 * single global window — Phase 2 introduces per-tenant overrides via
 * {@code api_rate_limit_config.audit_retention_days} (a join in the
 * delete SQL).
 *
 * <p>Mirrors the cron-tick pattern of
 * {@link com.interviewme.security.jwk.JwkRotationScheduler}: scheduled
 * thunk wraps the work in try/catch so a transient DB error never
 * crashes the scheduler thread; result is INFO-logged with row count
 * + duration.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class Oauth2AuditPurgeScheduler {

    private final Oauth2AuditLogService auditLogService;

    @Value("${interviewme.audit.retention-days:90}")
    private int retentionDays;

    /**
     * Daily at 04:00 UTC. Cron syntax: {@code sec min hour dom mon dow}.
     */
    @Scheduled(cron = "0 0 4 * * *", zone = "UTC")
    public void scheduledPurge() {
        try {
            purgeNow();
        } catch (Exception e) {
            log.error("oauth2 audit purge tick failed", e);
        }
    }

    /**
     * Public entrypoint for manual / test-driven purge. Returns the
     * number of rows deleted.
     */
    public int purgeNow() {
        OffsetDateTime cutoff = OffsetDateTime.now().minus(Duration.ofDays(retentionDays));
        long start = System.currentTimeMillis();
        int deleted = auditLogService.purgeOlderThan(cutoff);
        long elapsedMs = System.currentTimeMillis() - start;
        log.info("oauth2 audit purge complete deleted={} cutoff={} elapsedMs={}",
            deleted, cutoff, elapsedMs);
        return deleted;
    }
}
