package com.interviewme.aichat.observability.langfuse;

import com.interviewme.aichat.observability.ObservabilityErasure;
import com.interviewme.aichat.observability.Pseudonymizer;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Forget-me for traces: recomputes the pseudonyms the exporter used (same HMAC key) and asks
 * Langfuse to delete every trace in those sessions / of those subjects.
 *
 * <p>Runs on its own single-thread executor so the forget-me transaction (the authoritative
 * DB deletion) never waits on, or fails because of, the Langfuse API. Langfuse applies the
 * deletion asynchronously too, so a subject's traces can stay visible for minutes — the
 * comparison doc records that as a gap versus main's in-transaction {@code rag_audit} delete.
 */
@Slf4j
public class LangfuseErasure implements ObservabilityErasure, AutoCloseable {

    private final LangfuseApiClient api;
    private final Pseudonymizer pseudonymizer;
    private final ExecutorService executor;

    public LangfuseErasure(LangfuseApiClient api, Pseudonymizer pseudonymizer, ExecutorService executor) {
        this.api = api;
        this.pseudonymizer = pseudonymizer;
        this.executor = executor;
    }

    @Override
    public void eraseChatSessions(Collection<String> sessionTokens) {
        Set<String> sessions = pseudonyms("chat_session", sessionTokens);
        if (sessions.isEmpty()) return;
        executor.execute(() -> {
            Set<String> traceIds = new LinkedHashSet<>();
            sessions.forEach(s -> traceIds.addAll(api.traceIdsBySession(s)));
            int sent = api.deleteTraces(traceIds);
            log.info("langfuse erasure sessions={} traces={} sent={}", sessions.size(), traceIds.size(), sent);
        });
    }

    @Override
    public void eraseSubjects(String kind, Collection<?> rawIds) {
        Set<String> users = pseudonyms(kind, rawIds);
        if (users.isEmpty()) return;
        executor.execute(() -> {
            Set<String> traceIds = new LinkedHashSet<>();
            users.forEach(u -> traceIds.addAll(api.traceIdsByUser(u)));
            int sent = api.deleteTraces(traceIds);
            log.info("langfuse erasure kind={} subjects={} traces={} sent={}", kind, users.size(), traceIds.size(), sent);
        });
    }

    /** Lets queued erasures finish (bounded) on shutdown. */
    @Override
    public void close() {
        executor.shutdown();
        try {
            executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Set<String> pseudonyms(String kind, Collection<?> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw == null) return out;
        raw.stream().filter(Objects::nonNull).map(r -> pseudonymizer.of(kind, r))
            .filter(Objects::nonNull).forEach(out::add);
        return out;
    }
}
