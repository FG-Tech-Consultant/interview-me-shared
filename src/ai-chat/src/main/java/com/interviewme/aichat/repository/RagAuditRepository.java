package com.interviewme.aichat.repository;

import com.interviewme.aichat.model.RagAuditRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Spec 043 — persistence + aggregate reads for RAG audit rows.
 */
public interface RagAuditRepository extends JpaRepository<RagAuditRecord, Long> {

    /**
     * Per-strategy aggregate stats for one tenant over [from, to]. DEFAULT
     * pipeline (null requested_strategy) is grouped under the label 'DEFAULT'.
     * Native so we can COALESCE the label and average nullable cost/quality
     * columns in one pass.
     */
    @Query(value = """
        SELECT COALESCE(requested_strategy, 'DEFAULT') AS strategy,
               COUNT(*)                                AS msgCount,
               AVG(total_ms)                           AS avgLatencyMs,
               AVG(input_tokens)                       AS avgInputTokens,
               AVG(output_tokens)                      AS avgOutputTokens,
               AVG(total_tokens)                       AS avgTotalTokens,
               AVG(est_total_cost)                     AS avgTotalCost,
               AVG(faithfulness)                       AS avgFaithfulness,
               AVG(relevance)                          AS avgRelevance,
               AVG(groundedness)                       AS avgGroundedness
        FROM rag_audit
        WHERE tenant_id = :tenantId
          AND created_at >= :from
          AND created_at < :to
        GROUP BY COALESCE(requested_strategy, 'DEFAULT')
        ORDER BY msgCount DESC
        """, nativeQuery = true)
    List<StrategyStatsRow> aggregateByStrategy(@Param("tenantId") Long tenantId,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to);

    /**
     * Spec 050 — the same aggregates grouped by prompt template revision. Rows with a
     * NULL prompt_hash (pre-spec-050, or a turn whose template could not be resolved)
     * are excluded rather than bucketed as 'unknown': averaging an unknown mix of
     * revisions together produces a number that looks comparable but is not.
     */
    @Query(value = """
        SELECT prompt_hash        AS promptHash,
               COUNT(*)           AS msgCount,
               MIN(created_at)    AS firstSeen,
               MAX(created_at)    AS lastSeen,
               AVG(total_ms)      AS avgLatencyMs,
               AVG(total_tokens)  AS avgTotalTokens,
               AVG(est_total_cost) AS avgTotalCost,
               AVG(faithfulness)  AS avgFaithfulness,
               AVG(relevance)     AS avgRelevance,
               AVG(groundedness)  AS avgGroundedness
        FROM rag_audit
        WHERE tenant_id = :tenantId
          AND created_at >= :from
          AND created_at < :to
          AND prompt_hash IS NOT NULL
        GROUP BY prompt_hash
        ORDER BY MAX(created_at) DESC
        """, nativeQuery = true)
    List<PromptStatsRow> aggregateByPromptHash(@Param("tenantId") Long tenantId,
                                               @Param("from") OffsetDateTime from,
                                               @Param("to") OffsetDateTime to);

    /** Projection for {@link #aggregateByPromptHash}. */
    interface PromptStatsRow {
        String getPromptHash();
        long getMsgCount();
        // Native query over timestamptz: Hibernate 6.6 yields Instant, and Spring Data
        // cannot project Instant -> OffsetDateTime (500 on /rag-audit/stats). Convert in the service.
        java.time.Instant getFirstSeen();
        java.time.Instant getLastSeen();
        Double getAvgLatencyMs();
        Double getAvgTotalTokens();
        Double getAvgTotalCost();
        Double getAvgFaithfulness();
        Double getAvgRelevance();
        Double getAvgGroundedness();
    }

    /**
     * Spec 050 — retention purge. A rag_audit row embeds the visitor's question,
     * the retrieved candidate context and the full answer, so it is personal data
     * with a finite lawful retention window, not an eternal metrics table.
     * Deleted in bounded batches so a first run over a large backlog cannot hold
     * a multi-million-row lock.
     */
    @Modifying
    @Query(value = """
        DELETE FROM rag_audit
         WHERE id IN (SELECT id FROM rag_audit WHERE created_at < :cutoff LIMIT :batchSize)
        """, nativeQuery = true)
    int purgeOlderThan(@Param("cutoff") OffsetDateTime cutoff, @Param("batchSize") int batchSize);

    /**
     * Spec 050 — removes audit rows whose {@code chat_session} is gone.
     *
     * <p>The observed cause is an async race: the audit write is {@code @Async}, so a
     * forget-me request landing between the chat response and that write deletes a
     * session the audit row is then attached to. The token-scoped delete already ran
     * and found nothing, and the row's {@code visitor_id} is often NULL, so neither
     * subject-scoped delete can reach it. Reproduced on DEV during spec 050
     * verification. Any other path that removes a {@code chat_session} row leaves the
     * same residue ({@code chat_session}'s foreign keys are NO ACTION, so nothing
     * cascades into {@code rag_audit} either).
     *
     * <p>A row whose session no longer exists has no owner and is unreachable by any
     * subject-scoped query, so deleting it is unconditionally correct. Rows with a NULL
     * {@code session_id} are left alone — they were never session-linked.
     */
    @Modifying
    @Query(value = """
        DELETE FROM rag_audit
         WHERE id IN (
           SELECT ra.id FROM rag_audit ra
            WHERE ra.session_id IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM chat_session cs WHERE cs.id = ra.session_id)
            LIMIT :batchSize)
        """, nativeQuery = true)
    int purgeOrphaned(@Param("batchSize") int batchSize);

    /** Projection for {@link #aggregateByStrategy}. */
    interface StrategyStatsRow {
        String getStrategy();
        long getMsgCount();
        Double getAvgLatencyMs();
        Double getAvgInputTokens();
        Double getAvgOutputTokens();
        Double getAvgTotalTokens();
        Double getAvgTotalCost();
        Double getAvgFaithfulness();
        Double getAvgRelevance();
        Double getAvgGroundedness();
    }
}
