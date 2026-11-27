package com.interviewme.aidashboard.quality;

import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.eval.RagasEvaluator;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.service.RagAuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Spec 058 — re-judges past chat turns that were never scored (online judging was off).
 *
 * <p>Everything the judge needs is already persisted: the question in {@code rag_audit.question},
 * the retrieved context inside {@code rag_audit.trace.finalPrompt.text} (between the CONTEXT header
 * and the FINAL SCOPE CHECK block that {@code ChatService.buildSystemPrompt} writes), and the answer
 * in {@code chat_message.content}. Nothing is re-generated: the visitor's real answer is graded.
 *
 * <p>Runs in its own small pool, one job at a time, newest turns first, and writes through
 * {@link RagAuditService#applyScores} so the "null = not measured" rule is the same as online.
 * With cross-family judging on, each answer is graded by the other model family.
 */
@Service
@Slf4j
public class RagAuditRejudgeService {

    static final String CONTEXT_HEADER = "CONTEXT (use ALL of this data to answer questions):\n";
    static final String CONTEXT_END = "\n\nFINAL SCOPE CHECK";

    private final NamedParameterJdbcTemplate jdbc;
    private final RagasEvaluator evaluator;
    private final JudgeClient judgeClient;
    private final RagAuditService ragAuditService;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private volatile Status status = Status.idle();

    public RagAuditRejudgeService(NamedParameterJdbcTemplate jdbc, RagasEvaluator evaluator,
                                  JudgeClient judgeClient, RagAuditService ragAuditService) {
        this.jdbc = jdbc;
        this.evaluator = evaluator;
        this.judgeClient = judgeClient;
        this.ragAuditService = ragAuditService;
    }

    /** Progress of the current (or last) job. Counters only — never text. */
    public record Status(boolean running, String scope, int days, int total, int done, int scored,
                         int skipped, int failed, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                         boolean stopped) {
        static Status idle() {
            return new Status(false, null, 0, 0, 0, 0, 0, 0, null, null, false);
        }
    }

    public Status status() {
        return status;
    }

    public void stop() {
        stopRequested.set(true);
    }

    /**
     * Starts a job unless one is running.
     *
     * @param tenantId     null = every tenant (platform admin), otherwise that tenant only
     * @param visitorsOnly skip test-mode turns (those carry a requested strategy)
     * @return the status right after the start, or the running job's status if one was running
     */
    public Status start(Long tenantId, int days, int limit, boolean visitorsOnly, int concurrency) {
        if (!running.compareAndSet(false, true)) {
            return status;
        }
        int d = Math.max(1, Math.min(days, 365));
        int lim = Math.max(1, Math.min(limit, 20_000));
        int threads = Math.max(1, Math.min(concurrency, 4));
        List<Long> ids;
        try {
            ids = pendingIds(tenantId, d, lim, visitorsOnly);
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
        stopRequested.set(false);
        OffsetDateTime started = OffsetDateTime.now();
        String scope = tenantId == null ? "platform" : "tenant";
        AtomicInteger done = new AtomicInteger();
        AtomicInteger scored = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        status = new Status(true, scope, d, ids.size(), 0, 0, 0, 0, started, null, false);
        log.info("rag rejudge start scope={} days={} turns={} threads={}", scope, d, ids.size(), threads);

        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "rag-rejudge");
            t.setDaemon(true);
            return t;
        });
        for (Long id : ids) {
            pool.submit(() -> {
                if (stopRequested.get()) return;
                try {
                    switch (judgeOne(id)) {
                        case SCORED -> scored.incrementAndGet();
                        case SKIPPED -> skipped.incrementAndGet();
                        case FAILED -> failed.incrementAndGet();
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                    log.warn("rag rejudge auditId={} failed: {}", id, e.toString());
                } finally {
                    done.incrementAndGet();
                    status = new Status(true, scope, d, ids.size(), done.get(), scored.get(),
                        skipped.get(), failed.get(), started, null, stopRequested.get());
                }
            });
        }
        pool.shutdown();
        Thread waiter = new Thread(() -> {
            try {
                pool.awaitTermination(2, TimeUnit.DAYS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                status = new Status(false, scope, d, ids.size(), done.get(), scored.get(), skipped.get(),
                    failed.get(), started, OffsetDateTime.now(), stopRequested.get());
                running.set(false);
                log.info("rag rejudge end {}", status);
            }
        }, "rag-rejudge-waiter");
        waiter.setDaemon(true);
        waiter.start();
        return status;
    }

    enum Outcome { SCORED, SKIPPED, FAILED }

    Outcome judgeOne(Long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT ra.tenant_id, ra.question, ra.provider,
                   ra.trace -> 'finalPrompt' ->> 'text' AS prompt, cm.content AS answer
              FROM rag_audit ra
              JOIN chat_message cm ON cm.id = ra.chat_message_id
             WHERE ra.id = :id
            """, new MapSqlParameterSource("id", id));
        if (rows.isEmpty()) return Outcome.SKIPPED;
        Map<String, Object> r = rows.get(0);
        String question = (String) r.get("question");
        String answer = (String) r.get("answer");
        String context = extractContext((String) r.get("prompt"));
        if (isBlank(question) || isBlank(answer) || context == null) return Outcome.SKIPPED;
        Long tenantId = ((Number) r.get("tenant_id")).longValue();
        String judge = judgeClient.crossFamilyJudge((String) r.get("provider"));
        RagasScores scores = judgeClient.withProvider(judge,
            () -> evaluator.evaluate(tenantId, question, context, answer));
        if (!scores.hasAnyScore() && scores.claimsTotal() == null) return Outcome.FAILED;
        ragAuditService.applyScores(id, scores);
        return Outcome.SCORED;
    }

    /** The retrieved context as the live judge saw it, cut out of the persisted system prompt. */
    static String extractContext(String prompt) {
        if (prompt == null) return null;
        int start = prompt.indexOf(CONTEXT_HEADER);
        if (start < 0) return null;
        start += CONTEXT_HEADER.length();
        int end = prompt.indexOf(CONTEXT_END, start);
        String ctx = (end < 0 ? prompt.substring(start) : prompt.substring(start, end)).strip();
        return ctx.isEmpty() ? null : ctx;
    }

    private List<Long> pendingIds(Long tenantId, int days, int limit, boolean visitorsOnly) {
        MapSqlParameterSource p = new MapSqlParameterSource()
            .addValue("from", OffsetDateTime.now().minusDays(days))
            .addValue("limit", limit);
        StringBuilder sql = new StringBuilder("""
            SELECT ra.id FROM rag_audit ra
              JOIN chat_message cm ON cm.id = ra.chat_message_id
             WHERE ra.created_at >= :from
               AND ra.faithfulness IS NULL AND ra.relevance IS NULL AND ra.claims_total IS NULL
               AND cm.status <> 'FAILED'
               AND coalesce(cm.content, '') <> ''
            """);
        if (tenantId != null) {
            sql.append(" AND ra.tenant_id = :tenantId");
            p.addValue("tenantId", tenantId);
        }
        if (visitorsOnly) {
            sql.append(" AND ra.requested_strategy IS NULL");
        }
        sql.append(" ORDER BY ra.id DESC LIMIT :limit");
        return jdbc.queryForList(sql.toString(), p, Long.class);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
