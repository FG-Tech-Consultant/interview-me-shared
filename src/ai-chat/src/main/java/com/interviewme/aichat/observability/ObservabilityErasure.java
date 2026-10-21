package com.interviewme.aichat.observability;

import java.util.Collection;

/**
 * LGPD art. 18 (eliminação) for data that left the database. main deletes {@code rag_audit}
 * rows in {@code ForgetMeService}; once traces live in Langfuse, a forget-me must also reach
 * them. Implementations are best-effort and asynchronous (Langfuse deletes are themselves
 * async, ~15 min) — the DB deletion stays the authoritative, transactional part.
 */
public interface ObservabilityErasure {

    /** Deletes every trace whose Langfuse session is one of these chat-session tokens. */
    void eraseChatSessions(Collection<String> sessionTokens);

    /** Deletes every trace whose Langfuse user is one of these subjects (e.g. kind=visitor). */
    void eraseSubjects(String kind, Collection<?> rawIds);

    ObservabilityErasure NOOP = new ObservabilityErasure() {
        @Override public void eraseChatSessions(Collection<String> sessionTokens) { }
        @Override public void eraseSubjects(String kind, Collection<?> rawIds) { }
    };
}
