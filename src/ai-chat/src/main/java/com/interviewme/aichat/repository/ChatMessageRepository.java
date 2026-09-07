package com.interviewme.aichat.repository;

import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    List<ChatMessage> findTop10BySessionIdOrderByCreatedAtDesc(Long sessionId);

    /** Spec 043 — configurable-size recent history (see ai.chat.max-context-messages). */
    List<ChatMessage> findBySessionIdOrderByCreatedAtDesc(Long sessionId, Pageable pageable);

    List<ChatMessage> findBySessionIdOrderByCreatedAtAsc(Long sessionId);

    long countBySessionIdAndRoleAndCreatedAtAfter(Long sessionId, ChatMessageRole role, Instant after);

    /**
     * Spec 049 — 1-based turn index for telemetry: called right after the USER
     * message of the current turn is saved, so the count IS this turn's number.
     * Indexed by (session_id) — one cheap COUNT next to an LLM round-trip.
     */
    long countBySessionIdAndRole(Long sessionId, ChatMessageRole role);

    long countByTenantIdAndCreatedAtBetween(Long tenantId, Instant start, Instant end);

    long countByTenantId(Long tenantId);
}
