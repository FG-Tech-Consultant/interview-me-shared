package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.RagAuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 050 — rag_audit retention. These rows carry the visitor's question, the retrieved
 * candidate context and the answer, so an unbounded table is a standing LGPD exposure.
 */
class RagAuditPurgeSchedulerTest {

    private RagAuditRepository repository;
    private AiProperties props;
    private RagAuditPurgeScheduler scheduler;

    @BeforeEach
    void setUp() {
        repository = mock(RagAuditRepository.class);
        props = new AiProperties();

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus status = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(status);

        scheduler = new RagAuditPurgeScheduler(repository, props, txManager);
    }

    @Test
    void purgesRowsOlderThanTheRetentionWindow() {
        props.getAudit().setRetentionDays(30);
        props.getAudit().setPurgeBatchSize(100);
        when(repository.purgeOlderThan(any(), anyInt())).thenReturn(10); // < batch → drained

        int deleted = scheduler.purgeNow();

        assertThat(deleted).isEqualTo(10);

        ArgumentCaptor<OffsetDateTime> cutoff = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(repository).purgeOlderThan(cutoff.capture(), anyInt());
        OffsetDateTime expected = OffsetDateTime.now().minus(Duration.ofDays(30));
        assertThat(cutoff.getValue())
            .isAfter(expected.minusMinutes(1))
            .isBefore(expected.plusMinutes(1));
    }

    /** A full batch means more may remain, so the purge keeps going until it drains. */
    @Test
    void keepsBatchingUntilTheBacklogDrains() {
        props.getAudit().setPurgeBatchSize(50);
        when(repository.purgeOlderThan(any(), anyInt()))
            .thenReturn(50)
            .thenReturn(50)
            .thenReturn(7);

        int deleted = scheduler.purgeNow();

        assertThat(deleted).isEqualTo(107);
        verify(repository, times(3)).purgeOlderThan(any(), anyInt());
    }

    /** Retention disabled must not purge by age — but orphans are not an age problem. */
    @Test
    void retentionDisabledSkipsTheAgeBasedPurge() {
        props.getAudit().setRetentionDays(0);

        assertThat(scheduler.purgeNow()).isZero();
        verify(repository, never()).purgeOlderThan(any(), anyInt());
    }

    @Test
    void negativeRetentionAlsoDisablesTheAgeBasedPurge() {
        props.getAudit().setRetentionDays(-1);

        assertThat(scheduler.purgeNow()).isZero();
        verify(repository, never()).purgeOlderThan(any(), anyInt());
    }

    /**
     * Spec 050 — orphans are rows whose chat_session is gone: either the async audit
     * write landed after a forget-me deleted the session, or an account deletion
     * cascaded chat_session. Both left the full conversation behind, and neither is
     * reachable by any subject-scoped delete, so the sweep must run even when the
     * age-based retention is switched off.
     */
    @Test
    void orphanSweepRunsEvenWithRetentionDisabled() {
        props.getAudit().setRetentionDays(0);
        props.getAudit().setPurgeBatchSize(100);
        when(repository.purgeOrphaned(anyInt())).thenReturn(3);

        assertThat(scheduler.purgeNow()).isEqualTo(3);
        verify(repository).purgeOrphaned(100);
        verify(repository, never()).purgeOlderThan(any(), anyInt());
    }

    @Test
    void orphanSweepBatchesUntilDrained() {
        props.getAudit().setRetentionDays(0);
        props.getAudit().setPurgeBatchSize(50);
        when(repository.purgeOrphaned(anyInt()))
            .thenReturn(50)
            .thenReturn(50)
            .thenReturn(2);

        assertThat(scheduler.purgeNow()).isEqualTo(102);
        verify(repository, times(3)).purgeOrphaned(anyInt());
    }

    @Test
    void totalCombinesExpiredAndOrphanedRows() {
        props.getAudit().setRetentionDays(30);
        props.getAudit().setPurgeBatchSize(100);
        when(repository.purgeOrphaned(anyInt())).thenReturn(4);
        when(repository.purgeOlderThan(any(), anyInt())).thenReturn(6);

        assertThat(scheduler.purgeNow()).isEqualTo(10);
    }

    /** A transient DB fault must not kill the scheduler thread. */
    @Test
    void scheduledTickSwallowsFailures() {
        when(repository.purgeOlderThan(any(), anyInt())).thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> scheduler.scheduledPurge()).doesNotThrowAnyException();
    }
}
