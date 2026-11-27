package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.aichat.model.RagAuditRecord;
import com.interviewme.aichat.repository.RagAuditRepository;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.service.RagasEvaluationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.service.LlmRouterService;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;

/** Spec 043 — audit persistence builds the row, scores it, and never throws. */
class RagAuditServiceTest {

    private RagAuditRepository repository;
    private RagasEvaluationService ragas;
    private AiProperties props;
    private RagAuditService service;
    private JudgeClient judgeClient;

    @BeforeEach
    void setUp() {
        repository = mock(RagAuditRepository.class);
        ragas = mock(RagasEvaluationService.class);
        props = new AiProperties(); // audit.enabled + ragasEnabled default true
        judgeClient = new JudgeClient(mock(LlmRouterService.class), props);
        service = new RagAuditService(repository, ragas, props, judgeClient);
    }

    private RagAuditService.AuditContext ctx(String answer) {
        return new RagAuditService.AuditContext(
            1L, 2L, 3L, 4L, 5L, "question?", "ADVANCED_FULL",
            120, 3400, "retrieved context", answer);
    }

    private RagTrace trace() {
        RagTrace t = new RagTrace();
        t.setStrategy("ADVANCED_FULL");
        t.setResolvedPath("ADVANCED_FULL");
        t.setFinalPrompt("SYSTEM", new RagTraceDto.TokenBreakdown(5, 5, 5, 5));
        t.setLlm("openai", "claude-sonnet-4", 900L, 100, 40, 140, 100, false, "answer");
        t.setCost(new CostEstimate(new BigDecimal("0.001"), new BigDecimal("0.002"),
            new BigDecimal("0.003"), "claude-sonnet-4", false));
        return t;
    }

    @Test
    void persistsRowAndStoresRagasScores() {
        AtomicReference<RagAuditRecord> saved = new AtomicReference<>();
        when(repository.save(any(RagAuditRecord.class))).thenAnswer(inv -> {
            RagAuditRecord r = inv.getArgument(0);
            if (r.getId() == null) r.setId(42L);
            saved.set(r);
            return r;
        });
        when(repository.findById(42L)).thenAnswer(inv -> Optional.of(saved.get()));
        when(ragas.evaluate(anyLong(), anyString(), anyString(), anyString()))
            .thenReturn(new RagasScores(0.9, 0.8, null, null, 10, 9, "judge-model", List.of()));

        service.recordAndEvaluate(ctx("answer"), trace());

        assertThat(saved.get()).isNotNull();
        assertThat(saved.get().getTenantId()).isEqualTo(1L);
        assertThat(saved.get().getChatMessageId()).isEqualTo(4L);
        assertThat(saved.get().getRequestedStrategy()).isEqualTo("ADVANCED_FULL");
        assertThat(saved.get().getModel()).isEqualTo("claude-sonnet-4");
        assertThat(saved.get().getInputTokens()).isEqualTo(100);
        assertThat(saved.get().getEstTotalCost()).isEqualByComparingTo("0.003");
        assertThat(saved.get().getFaithfulness()).isEqualTo(0.9);
        assertThat(saved.get().getRelevance()).isEqualTo(0.8);
        assertThat(saved.get().getClaimsTotal()).isEqualTo(10);
        assertThat(saved.get().getClaimsSupported()).isEqualTo(9);
        assertThat(saved.get().getJudgeModel()).isEqualTo("judge-model");
        verify(ragas).evaluate(anyLong(), anyString(), anyString(), anyString());
    }

    /**
     * Spec 050 — an unmeasurable turn (judge down, or not sampled) must leave the
     * quality columns NULL. Writing 0.0 would be indistinguishable from a real collapse
     * and would drag every dashboard average toward the floor.
     */
    @Test
    void unmeasuredScoresLeaveQualityColumnsNull() {
        AtomicReference<RagAuditRecord> saved = new AtomicReference<>();
        when(repository.save(any(RagAuditRecord.class))).thenAnswer(inv -> {
            RagAuditRecord r = inv.getArgument(0);
            if (r.getId() == null) r.setId(42L);
            saved.set(r);
            return r;
        });
        when(ragas.evaluate(anyLong(), anyString(), anyString(), anyString()))
            .thenReturn(RagasScores.empty(null, List.of("skipped:not-sampled")));

        service.recordAndEvaluate(ctx("answer"), trace());

        assertThat(saved.get().getFaithfulness()).isNull();
        assertThat(saved.get().getRelevance()).isNull();
        // Only the initial persist — no second save for a scoring pass that measured nothing.
        verify(repository, times(1)).save(any());
    }

    @Test
    void skipsRagasWhenNoAnswer() {
        when(repository.save(any(RagAuditRecord.class))).thenAnswer(inv -> {
            RagAuditRecord r = inv.getArgument(0);
            r.setId(1L);
            return r;
        });
        service.recordAndEvaluate(ctx(null), trace());
        verify(repository, times(1)).save(any());
        verifyNoInteractions(ragas);
    }

    @Test
    void disabledAuditWritesNothing() {
        props.getAudit().setEnabled(false);
        service.recordAndEvaluate(ctx("answer"), trace());
        verifyNoInteractions(repository);
        verifyNoInteractions(ragas);
    }

    @Test
    void swallowsPersistFailure() {
        when(repository.save(any())).thenThrow(new RuntimeException("db down"));
        assertThatCode(() -> service.recordAndEvaluate(ctx("answer"), trace()))
            .doesNotThrowAnyException();
    }

    @Test
    void ragasDisabledStillPersists() {
        props.getAudit().setRagasEnabled(false);
        when(repository.save(any(RagAuditRecord.class))).thenAnswer(inv -> {
            RagAuditRecord r = inv.getArgument(0);
            r.setId(1L);
            return r;
        });
        service.recordAndEvaluate(ctx("answer"), trace());
        verify(repository, times(1)).save(any());
        verifyNoInteractions(ragas);
    }

    @Test
    void crossFamilyJudgeGradesClaudeAnswersWithCodex() {
        props.getEval().setCrossFamily(true);
        RagAuditRecord saved = new RagAuditRecord();
        saved.setId(77L);
        when(repository.save(any())).thenReturn(saved);
        when(repository.findById(77L)).thenReturn(java.util.Optional.of(saved));
        AtomicReference<String> judgeSeen = new AtomicReference<>();
        when(ragas.evaluate(any(), any(), any(), any())).thenAnswer(inv -> {
            judgeSeen.set(judgeClient.judgeModel());
            return new com.interviewme.aichat.eval.RagasScores(0.9, 0.8, null, null, 2, 2,
                judgeClient.judgeModel(), java.util.List.of());
        });

        service.recordAndEvaluate(ctx("answer"), trace()); // trace generator = openai

        org.assertj.core.api.Assertions.assertThat(judgeSeen.get()).isEqualTo("provider:codex");
        org.assertj.core.api.Assertions.assertThat(saved.getJudgeModel()).isEqualTo("provider:codex");
        org.assertj.core.api.Assertions.assertThat(judgeClient.judgeModel()).isNull(); // override cleared
    }
}
