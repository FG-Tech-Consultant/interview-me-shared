package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.RagAuditStats;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.model.RagAuditRecord;
import com.interviewme.aichat.repository.RagAuditRepository;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.aichat.service.RagasEvaluationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 043 — persists one {@link RagAuditRecord} per answered public profile
 * chat message and (optionally) scores it with RAGAS. Runs entirely off the
 * chat hot path via {@link Async}; every failure is logged and swallowed so a
 * broken audit never affects the visitor's chat.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RagAuditService {

    private final RagAuditRepository repository;
    private final RagasEvaluationService ragasService;
    private final AiProperties aiProperties;
    private final JudgeClient judgeClient;

    /** Immutable bundle of the linkage + timing the caller measured. */
    public record AuditContext(
        Long tenantId,
        Long profileId,
        Long sessionId,
        Long chatMessageId,
        Long visitorId,
        String question,
        String requestedStrategy,
        int retrievalMs,
        int totalMs,
        String retrievedContext,
        String answer
    ) {}

    @Async
    public void recordAndEvaluate(AuditContext ctx, RagTrace trace) {
        if (!aiProperties.getAudit().isEnabled()) {
            return;
        }
        Long id;
        try {
            id = persist(ctx, trace.toDto());
        } catch (Exception e) {
            log.warn("RAG audit persist failed tenantId={} msgId={}: {}",
                ctx.tenantId(), ctx.chatMessageId(), e.getMessage());
            return;
        }

        if (!aiProperties.getAudit().isRagasEnabled()
                || ctx.answer() == null || ctx.answer().isBlank()
                || ctx.retrievedContext() == null) {
            return;
        }
        try {
            // Spec 058 — cross-family judge: the model that wrote the answer does not grade it.
            RagTraceDto.LlmMeta llm = trace.toDto().llm();
            String generator = llm != null ? llm.provider() : null;
            RagasScores scores = judgeClient.withProvider(judgeClient.crossFamilyJudge(generator),
                () -> ragasService.evaluate(
                    ctx.tenantId(), ctx.question(), ctx.retrievedContext(), ctx.answer()));
            updateQuality(id, scores);
        } catch (Exception e) {
            log.warn("RAG audit RAGAS scoring failed auditId={}: {}", id, e.getMessage());
        }
    }

    // Called only from the @Async method; Spring Data save() carries its own
    // per-call transaction, so no @Transactional here (self-invocation would
    // bypass the proxy anyway).
    private Long persist(AuditContext ctx, RagTraceDto dto) {
        RagAuditRecord row = new RagAuditRecord();
        row.setRef(dto.ref());
        row.setTenantId(ctx.tenantId());
        row.setProfileId(ctx.profileId());
        row.setSessionId(ctx.sessionId());
        row.setChatMessageId(ctx.chatMessageId());
        row.setVisitorId(ctx.visitorId());
        row.setCreatedAt(OffsetDateTime.now());
        row.setQuestion(ctx.question());
        row.setRequestedStrategy(ctx.requestedStrategy());
        row.setResolvedPath(dto.resolvedPath());
        row.setFallbackUsed(dto.fallbackUsed());
        row.setFallbackReason(dto.fallbackReason());
        row.setRetrievalMs(ctx.retrievalMs());
        row.setTotalMs(ctx.totalMs());

        RagTraceDto.LlmMeta llm = dto.llm();
        if (llm != null) {
            row.setProvider(llm.provider());
            row.setModel(llm.model());
            row.setInputTokens(llm.inputTokens());
            row.setOutputTokens(llm.outputTokens());
            row.setTotalTokens(llm.totalTokens());
        }
        RagTraceDto.FinalPrompt fp = dto.finalPrompt();
        if (fp != null) {
            row.setPromptChars(fp.chars());
            row.setPromptTokens(fp.tokens());
            row.setPromptBreakdown(breakdownMap(fp.breakdown()));
            row.setPromptHash(fp.templateHash()); // spec 050
        }
        CostEstimate cost = dto.cost();
        if (cost != null) {
            row.setEstInputCost(cost.inputUsd());
            row.setEstOutputCost(cost.outputUsd());
            row.setEstTotalCost(cost.totalUsd());
            row.setPricingModel(cost.pricingModel());
            row.setUnpriced(cost.unpriced());
        } else {
            row.setUnpriced(true);
        }
        row.setTrace(dto);
        row.setWarnings(dto.warnings());

        return repository.save(row).getId();
    }

    /**
     * Spec 050 — writes only what was actually measured. A null score means "not
     * measured" (judge unreachable, turn not sampled, metric needs ground truth) and is
     * stored as NULL so AVG() ignores it; coercing it to 0.0 would be indistinguishable
     * from a real quality collapse.
     */
    /** Spec 058 — writes scores produced by the historical re-judge (same rules as online). */
    public void applyScores(Long id, RagasScores scores) {
        updateQuality(id, scores);
    }

    private void updateQuality(Long id, RagasScores scores) {
        if (!scores.hasAnyScore() && scores.claimsTotal() == null) {
            return; // nothing measured — skip the write entirely
        }
        repository.findById(id).ifPresent(row -> {
            row.setFaithfulness(clean(scores.faithfulness()));
            row.setRelevance(clean(scores.answerRelevancy()));
            row.setContextPrecision(clean(scores.contextPrecision()));
            row.setContextRecall(clean(scores.contextRecall()));
            row.setClaimsTotal(scores.claimsTotal());
            row.setClaimsSupported(scores.claimsSupported());
            row.setJudgeModel(scores.judgeModel());
            repository.save(row);
        });
    }

    @Transactional(readOnly = true)
    public RagAuditStats getStats(Long tenantId, OffsetDateTime from, OffsetDateTime to) {
        List<RagAuditStats.StrategyStat> perStrategy = new ArrayList<>();
        for (RagAuditRepository.StrategyStatsRow r : repository.aggregateByStrategy(tenantId, from, to)) {
            perStrategy.add(new RagAuditStats.StrategyStat(
                r.getStrategy(), r.getMsgCount(),
                r.getAvgLatencyMs(), r.getAvgInputTokens(), r.getAvgOutputTokens(), r.getAvgTotalTokens(),
                r.getAvgTotalCost(), r.getAvgFaithfulness(), r.getAvgRelevance(), r.getAvgGroundedness()));
        }
        // Spec 050 — same window, grouped by prompt revision. This is the join that
        // makes a quality regression attributable to a prompt change.
        List<RagAuditStats.PromptStat> perPromptHash = new ArrayList<>();
        for (RagAuditRepository.PromptStatsRow r : repository.aggregateByPromptHash(tenantId, from, to)) {
            perPromptHash.add(new RagAuditStats.PromptStat(
                r.getPromptHash(), r.getMsgCount(), utc(r.getFirstSeen()), utc(r.getLastSeen()),
                r.getAvgLatencyMs(), r.getAvgTotalTokens(), r.getAvgTotalCost(),
                r.getAvgFaithfulness(), r.getAvgRelevance(), r.getAvgGroundedness()));
        }
        return new RagAuditStats(perStrategy, perPromptHash);
    }

    private static Map<String, Integer> breakdownMap(RagTraceDto.TokenBreakdown b) {
        if (b == null) return null;
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("system", b.system());
        m.put("context", b.context());
        m.put("history", b.history());
        m.put("user", b.user());
        return m;
    }

    private static OffsetDateTime utc(java.time.Instant i) {
        return i == null ? null : i.atOffset(java.time.ZoneOffset.UTC);
    }

    /** RAGAS returns -1.0 sentinels for missing scores; keep only valid [0,1]. */
    private static Double clean(Double v) {
        return (v == null || v < 0) ? null : v;
    }
}
