package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.RagAuditRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Spec 050 — nightly retention purge for {@code rag_audit}.
 *
 * <p>Spec 043 made the audit table always-on, and every row embeds the visitor's
 * raw question, the retrieved candidate context, the conversation history and the
 * final answer. That is personal data under a finite lawful retention window, not
 * an eternal metrics table — so it ages out on
 * {@code interviewme.ai.audit.retention-days} (default 90).
 *
 * <p>Runs at 04:20 UTC, twenty minutes after {@code Oauth2AuditPurgeScheduler}, so
 * the two off-peak deletes do not contend for the same IO window. Deletes in
 * bounded batches inside their own transactions: the first run against a long
 * backlog would otherwise take one lock over millions of rows.
 *
 * <p>Aggregate quality/cost statistics are computed over the retained window only.
 * If you need longer-horizon trends, roll them up into a summary table rather than
 * extending retention on the raw rows.
 */
@Component
@Slf4j
public class RagAuditPurgeScheduler {

    /** Hard stop so a runaway backlog cannot spin the scheduler thread all night. */
    private static final int MAX_BATCHES_PER_RUN = 200;

    private final RagAuditRepository repository;
    private final AiProperties aiProperties;
    private final TransactionTemplate txTemplate;

    /**
     * Batches commit independently via {@link TransactionTemplate} rather than a
     * {@code @Transactional} method: {@link #purgeNow()} calls the batch itself, and
     * self-invocation never crosses the Spring proxy, so the annotation would be a
     * silent no-op.
     */
    public RagAuditPurgeScheduler(RagAuditRepository repository,
                                  AiProperties aiProperties,
                                  PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.aiProperties = aiProperties;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Daily at 04:20 UTC. Cron syntax: {@code sec min hour dom mon dow}. */
    @Scheduled(cron = "0 20 4 * * *", zone = "UTC")
    public void scheduledPurge() {
        try {
            purgeNow();
        } catch (Exception e) {
            log.error("rag_audit purge tick failed", e);
        }
    }

    /**
     * Public entrypoint for manual / test-driven purge.
     *
     * @return number of rows deleted (0 when retention is disabled)
     */
    public int purgeNow() {
        int batchSize = Math.max(1, aiProperties.getAudit().getPurgeBatchSize());

        // Orphan sweep runs regardless of the retention setting: an orphaned row is a
        // correctness problem, not an age problem. Disabling retention must not mean
        // keeping conversations whose owner already exercised deletion.
        int orphaned = purgeOrphans(batchSize);

        int retentionDays = aiProperties.getAudit().getRetentionDays();
        if (retentionDays <= 0) {
            log.debug("rag_audit retention purge skipped — retention disabled (orphans removed={})", orphaned);
            return orphaned;
        }
        OffsetDateTime cutoff = OffsetDateTime.now().minus(Duration.ofDays(retentionDays));
        long start = System.currentTimeMillis();

        int total = 0;
        int batches = 0;
        while (batches < MAX_BATCHES_PER_RUN) {
            int deleted = purgeBatch(cutoff, batchSize);
            total += deleted;
            batches++;
            if (deleted < batchSize) {
                break; // drained
            }
        }
        boolean capped = batches >= MAX_BATCHES_PER_RUN;
        log.info("rag_audit purge complete expired={} orphaned={} cutoff={} batches={} capped={} elapsedMs={}",
            total, orphaned, cutoff, batches, capped, System.currentTimeMillis() - start);
        if (capped) {
            log.warn("rag_audit purge hit the {}-batch cap — backlog remains, next tick continues",
                MAX_BATCHES_PER_RUN);
        }
        return total + orphaned;
    }

    /** Drains orphaned rows in batches, under the same per-run cap as the retention purge. */
    private int purgeOrphans(int batchSize) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
            Integer deleted = txTemplate.execute(status -> repository.purgeOrphaned(batchSize));
            int removed = deleted == null ? 0 : deleted;
            total += removed;
            if (removed < batchSize) {
                break;
            }
        }
        if (total > 0) {
            log.info("rag_audit orphan sweep removed={} (chat_session gone — typically a forget-me "
                + "that landed before the async audit write)", total);
        }
        return total;
    }

    /** Each batch commits on its own so an interrupted run keeps the rows it already removed. */
    private int purgeBatch(OffsetDateTime cutoff, int batchSize) {
        Integer deleted = txTemplate.execute(status -> repository.purgeOlderThan(cutoff, batchSize));
        return deleted == null ? 0 : deleted;
    }
}
