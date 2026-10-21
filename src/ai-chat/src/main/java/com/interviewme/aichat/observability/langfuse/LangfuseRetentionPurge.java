package com.interviewme.aichat.observability.langfuse;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;

/**
 * Nightly retention purge of Langfuse traces older than {@code langfuse.retention-days}.
 *
 * <p>main enforces a 90-day window on {@code rag_audit} ({@code RagAuditPurgeScheduler}),
 * because the question + answer it stores are visitor personal data with a finite lawful
 * retention. Langfuse's built-in data retention is an Enterprise (self-host) / Pro (Cloud)
 * feature, so on the MIT build the same obligation comes back as code — this class.
 */
@Slf4j
public class LangfuseRetentionPurge {

    private final LangfuseApiClient api;
    private final int retentionDays;

    public LangfuseRetentionPurge(LangfuseApiClient api, int retentionDays) {
        this.api = api;
        this.retentionDays = retentionDays;
    }

    @Scheduled(cron = "${langfuse.retention-cron:0 40 4 * * *}", zone = "UTC")
    public void purge() {
        if (retentionDays <= 0) {
            return;
        }
        try {
            Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
            Set<String> ids = api.traceIdsStartedBefore(cutoff);
            int sent = api.deleteTraces(ids);
            log.info("langfuse retention purge cutoff={} traces={} sent={}", cutoff, ids.size(), sent);
        } catch (Exception e) {
            log.warn("langfuse retention purge failed: {}", e.toString());
        }
    }
}
