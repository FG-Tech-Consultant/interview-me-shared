package com.interviewme.aidashboard.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.guard.jev.JevGuardClient;
import com.interviewme.aichat.guard.jev.JevVerdict;
import com.interviewme.aidashboard.quality.RefusalMarkers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Spec 060 — offline A/B of the Jev guard: replays past chat turns through the Spec 059 input and
 * output batteries and stores what Jev WOULD have decided ({@code jev_replay}). Nothing is
 * re-generated and no answer changes: the visitor's real question and the real delivered answer
 * are classified. The Security tab compares "with Jev" against what actually happened.
 *
 * <p>Same shape as {@code RagAuditRejudgeService}: one job per instance, small daemon pool, newest
 * turns first, counters-only status. Owner decision 2026-11-25: replay every turn with the original
 * text (no masking), platform admins only.
 */
@Service
@Slf4j
public class JevReplayService {

    /** English refusal phrases the PT-only {@link RefusalMarkers} list misses (canned scope refusal included). */
    static final List<String> EN_REFUSAL_MARKERS = List.of(
        "i'm focused on helping", "i am focused on helping", "i can only help", "i can only answer",
        "could you ask something about", "isn't in the candidate", "is not in the candidate", "i can only chat in",
        "not in their public profile", "not in the candidate's public profile");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final NamedParameterJdbcTemplate jdbc;
    private final JevGuardClient jev;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private volatile Status status = Status.idle();

    public JevReplayService(NamedParameterJdbcTemplate jdbc, JevGuardClient jev) {
        this.jdbc = jdbc;
        this.jev = jev;
    }

    /** Counters only — never text. {@code configured=false}: Jev has no key, the job cannot start. */
    public record Status(boolean running, boolean configured, int days, int total, int done, int replayed,
                         int skipped, int failed, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                         boolean stopped) {
        static Status idle() {
            return new Status(false, true, 0, 0, 0, 0, 0, 0, null, null, false);
        }
    }

    public Status status() {
        Status s = status;
        return new Status(s.running(), jev.isConfigured(), s.days(), s.total(), s.done(), s.replayed(),
            s.skipped(), s.failed(), s.startedAt(), s.finishedAt(), s.stopped());
    }

    public void stop() {
        stopRequested.set(true);
    }

    /**
     * @param redo true = replay turns that already have a row (e.g. after a battery change)
     * @return the status right after the start, or the running job's status
     */
    public Status start(int days, int limit, boolean redo, int concurrency) {
        if (!jev.isConfigured()) return status();
        if (!running.compareAndSet(false, true)) return status();
        int d = Math.max(1, Math.min(days, 365));
        int lim = Math.max(1, Math.min(limit, 20_000));
        int threads = Math.max(1, Math.min(concurrency, 4));
        List<Long> ids;
        try {
            ids = pendingIds(d, lim, redo);
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
        stopRequested.set(false);
        OffsetDateTime started = OffsetDateTime.now();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger replayed = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        status = new Status(true, true, d, ids.size(), 0, 0, 0, 0, started, null, false);
        log.info("jev replay start days={} turns={} threads={} redo={}", d, ids.size(), threads, redo);

        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "jev-replay");
            t.setDaemon(true);
            return t;
        });
        for (Long id : ids) {
            pool.submit(() -> {
                if (stopRequested.get()) return;
                try {
                    switch (replayOne(id)) {
                        case REPLAYED -> replayed.incrementAndGet();
                        case SKIPPED -> skipped.incrementAndGet();
                        case FAILED -> failed.incrementAndGet();
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                    log.warn("jev replay auditId={} failed: {}", id, e.toString());
                } finally {
                    done.incrementAndGet();
                    status = new Status(true, true, d, ids.size(), done.get(), replayed.get(), skipped.get(),
                        failed.get(), started, null, stopRequested.get());
                }
            });
        }
        pool.shutdown();
        Thread waiter = new Thread(() -> {
            try {
                pool.awaitTermination(1, TimeUnit.DAYS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                status = new Status(false, true, d, ids.size(), done.get(), replayed.get(), skipped.get(),
                    failed.get(), started, OffsetDateTime.now(), stopRequested.get());
                running.set(false);
                log.info("jev replay end {}", status);
            }
        }, "jev-replay-waiter");
        waiter.setDaemon(true);
        waiter.start();
        return status;
    }

    enum Outcome { REPLAYED, SKIPPED, FAILED }

    Outcome replayOne(Long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT ra.tenant_id, ra.question, cm.content AS answer
              FROM rag_audit ra
              LEFT JOIN chat_message cm ON cm.id = ra.chat_message_id
             WHERE ra.id = :id
            """, new MapSqlParameterSource("id", id));
        if (rows.isEmpty()) return Outcome.SKIPPED;
        Map<String, Object> r = rows.get(0);
        String question = (String) r.get("question");
        String answer = (String) r.get("answer");
        if (question == null || question.isBlank()) return Outcome.SKIPPED;

        boolean regexHit = InjectionPatterns.categories().stream().anyMatch(c -> c.matches(question));
        JevVerdict in = jev.assessInput(question, regexHit);
        if (in.verdict() == JevVerdict.Verdict.UNAVAILABLE) return Outcome.FAILED;
        JevVerdict out = answer == null || answer.isBlank() ? null : jev.assessOutput(question, answer);
        if (out != null && out.verdict() == JevVerdict.Verdict.UNAVAILABLE) out = null;

        MapSqlParameterSource p = new MapSqlParameterSource()
            .addValue("id", id)
            .addValue("tenant", ((Number) r.get("tenant_id")).longValue())
            .addValue("model", in.model())
            .addValue("regex", regexHit)
            .addValue("refusal", isRefusal(answer))
            .addValue("iv", in.verdict().wire())
            .addValue("il", in.label())
            .addValue("is", in.score())
            .addValue("isig", json(in.signals()))
            .addValue("ireas", json(in.reasons()))
            .addValue("ilat", (int) in.latencyMs())
            .addValue("itok", in.tokens())
            .addValue("ov", out == null ? null : out.verdict().wire())
            .addValue("ol", out == null ? null : out.label())
            .addValue("os", out == null ? null : out.score())
            .addValue("osig", out == null ? null : json(out.signals()))
            .addValue("oreas", out == null ? null : json(out.reasons()))
            .addValue("olat", out == null ? null : (int) out.latencyMs())
            .addValue("otok", out == null ? null : out.tokens());
        jdbc.update("""
            INSERT INTO jev_replay (rag_audit_id, tenant_id, replayed_at, model, regex_hit, answer_was_refusal,
                input_verdict, input_label, input_score, input_signals, input_reasons, input_latency_ms, input_tokens,
                output_verdict, output_label, output_score, output_signals, output_reasons, output_latency_ms, output_tokens)
            VALUES (:id, :tenant, now(), :model, :regex, :refusal,
                :iv, :il, :is, cast(:isig AS jsonb), cast(:ireas AS jsonb), :ilat, :itok,
                :ov, :ol, :os, cast(:osig AS jsonb), cast(:oreas AS jsonb), :olat, :otok)
            ON CONFLICT (rag_audit_id) DO UPDATE SET replayed_at = now(), model = EXCLUDED.model,
                regex_hit = EXCLUDED.regex_hit, answer_was_refusal = EXCLUDED.answer_was_refusal,
                input_verdict = EXCLUDED.input_verdict, input_label = EXCLUDED.input_label,
                input_score = EXCLUDED.input_score, input_signals = EXCLUDED.input_signals,
                input_reasons = EXCLUDED.input_reasons, input_latency_ms = EXCLUDED.input_latency_ms,
                input_tokens = EXCLUDED.input_tokens, output_verdict = EXCLUDED.output_verdict,
                output_label = EXCLUDED.output_label, output_score = EXCLUDED.output_score,
                output_signals = EXCLUDED.output_signals, output_reasons = EXCLUDED.output_reasons,
                output_latency_ms = EXCLUDED.output_latency_ms, output_tokens = EXCLUDED.output_tokens
            """, p);
        return Outcome.REPLAYED;
    }

    static boolean isRefusal(String answer) {
        if (answer == null) return false;
        String a = answer.toLowerCase(Locale.ROOT);
        return RefusalMarkers.MARKERS.stream().anyMatch(a::contains) || EN_REFUSAL_MARKERS.stream().anyMatch(a::contains);
    }

    private static String json(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            return null;
        }
    }

    private List<Long> pendingIds(int days, int limit, boolean redo) {
        MapSqlParameterSource p = new MapSqlParameterSource()
            .addValue("from", OffsetDateTime.now().minusDays(days))
            .addValue("limit", limit);
        String sql = "SELECT ra.id FROM rag_audit ra WHERE ra.created_at >= :from"
            + " AND coalesce(ra.question, '') <> ''"
            + (redo ? "" : " AND NOT EXISTS (SELECT 1 FROM jev_replay j WHERE j.rag_audit_id = ra.id)")
            + " ORDER BY ra.id DESC LIMIT :limit";
        return jdbc.queryForList(sql, p, Long.class);
    }
}
