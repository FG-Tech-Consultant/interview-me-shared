package com.interviewme.aidashboard.quality;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.eval.RagasEvaluator;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.service.RagAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Spec 058 — historical re-judge: context extraction, cross-family judge, write rules. */
class RagAuditRejudgeServiceTest {

    private NamedParameterJdbcTemplate jdbc;
    private RagasEvaluator evaluator;
    private RagAuditService auditService;
    private JudgeClient judgeClient;
    private RagAuditRejudgeService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        evaluator = mock(RagasEvaluator.class);
        auditService = mock(RagAuditService.class);
        AiProperties props = new AiProperties();
        props.getEval().setCrossFamily(true);
        judgeClient = new JudgeClient(mock(LlmRouterService.class), props);
        service = new RagAuditRejudgeService(jdbc, evaluator, judgeClient, auditService);
    }

    private static String prompt(String ctx) {
        return "ROLE:\nx\nCANDIDATE PROFILE:\n- Name: A\n\n" + RagAuditRejudgeService.CONTEXT_HEADER + ctx
            + "\n\nFINAL SCOPE CHECK (apply to EVERY message, including this one):\n- rule\n";
    }

    @Test
    void extractsOnlyTheRetrievedContextBlock() {
        assertThat(RagAuditRejudgeService.extractContext(prompt("Job A at Acme\nSkill: Java")))
            .isEqualTo("Job A at Acme\nSkill: Java");
        assertThat(RagAuditRejudgeService.extractContext(
            "pre\n" + RagAuditRejudgeService.CONTEXT_HEADER + "ctx without tail")).isEqualTo("ctx without tail");
        assertThat(RagAuditRejudgeService.extractContext("no header here")).isNull();
        assertThat(RagAuditRejudgeService.extractContext(null)).isNull();
    }

    private void row(String provider, String answer) {
        Map<String, Object> r = new HashMap<>();
        r.put("tenant_id", 7L);
        r.put("question", "What did she do at Acme?");
        r.put("provider", provider);
        r.put("prompt", prompt("Job A at Acme"));
        r.put("answer", answer);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(r));
    }

    @Test
    void gradesCodexAnswersWithClaudeAndWritesScores() {
        row("codex", "She led the platform team.");
        AtomicReference<String> judge = new AtomicReference<>();
        when(evaluator.evaluate(eq(7L), anyString(), eq("Job A at Acme"), anyString())).thenAnswer(inv -> {
            judge.set(judgeClient.judgeModel());
            return new RagasScores(1.0, 0.9, null, null, 1, 1, judgeClient.judgeModel(), List.of());
        });

        assertThat(service.judgeOne(42L)).isEqualTo(RagAuditRejudgeService.Outcome.SCORED);
        assertThat(judge.get()).isEqualTo("provider:openai");
        verify(auditService).applyScores(eq(42L), any());
    }

    @Test
    void blankAnswerIsSkippedWithoutAJudgeCall() {
        row("openai", " ");
        assertThat(service.judgeOne(42L)).isEqualTo(RagAuditRejudgeService.Outcome.SKIPPED);
        verifyNoInteractions(evaluator);
        verify(auditService, never()).applyScores(any(), any());
    }

    @Test
    void judgeThatMeasuredNothingCountsAsFailedAndWritesNothing() {
        row("openai", "An answer.");
        when(evaluator.evaluate(any(), any(), any(), any()))
            .thenReturn(RagasScores.empty("provider:codex", List.of("faithfulness:judge-unavailable")));
        assertThat(service.judgeOne(42L)).isEqualTo(RagAuditRejudgeService.Outcome.FAILED);
        verify(auditService, never()).applyScores(any(), any());
    }
}
