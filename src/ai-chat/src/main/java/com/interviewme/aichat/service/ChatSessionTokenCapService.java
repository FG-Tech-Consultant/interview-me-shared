package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.ChatSessionTokenCapExceededException;
import com.interviewme.aichat.model.ChatSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — per-session token cap
 * enforcement.
 *
 * <p>A public chat session may consume at most
 * {@code ai.chat.session-token-cap} (default 10_000) LLM tokens within
 * a rolling {@code ai.chat.session-token-window-hours} (default 24h).
 * Once the cap is reached, further messages 429 with
 * {@code chat_token_cap_exceeded} and a {@code Retry-After} pointing
 * to the window-end. When the elapsed time since
 * {@code tokens_window_start} crosses the window length, the running
 * total resets to 0 and a fresh window begins on the next call.
 *
 * <p>{@link #enforceBefore(ChatSession)} is called BEFORE the LLM
 * round-trip — it rejects when the existing total already exceeds the
 * cap. {@link #recordAfter(ChatSession, int)} is called AFTER the LLM
 * returns its {@code tokensUsed} count so the running total is
 * incremented for the next request. Both update the session in place;
 * the calling service is responsible for the {@code save()}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatSessionTokenCapService {

    private final AiProperties aiProperties;

    /**
     * Reject when the session has already burned more tokens than its
     * cap allows in the current rolling window. The window may roll
     * over inside this call — if (now - window_start) > window length,
     * we reset before the check (so the very-next message in a new
     * window goes through).
     */
    public void enforceBefore(ChatSession session) {
        if (session == null) {
            return;
        }
        rolloverIfWindowExpired(session);

        int cap = effectiveCap(session);
        int consumed = session.getTokensConsumed();
        if (consumed >= cap) {
            int retrySeconds = secondsUntilWindowEnds(session);
            log.info(
                "chat_token_cap_exceeded sessionId={} tenantId={} consumed={} cap={} retrySec={}",
                session.getId(), session.getTenantId(), consumed, cap, retrySeconds);
            throw new ChatSessionTokenCapExceededException(
                "Session token cap reached. Try again in " + retrySeconds + " seconds.",
                retrySeconds, consumed, cap);
        }
    }

    /**
     * Increment the running token total. The window start is set on
     * first usage of the session if absent. The caller persists the
     * session afterwards.
     */
    public void recordAfter(ChatSession session, int tokensUsed) {
        if (session == null || tokensUsed <= 0) {
            return;
        }
        rolloverIfWindowExpired(session);
        if (session.getTokensWindowStart() == null) {
            session.setTokensWindowStart(Instant.now());
        }
        session.setTokensConsumed(session.getTokensConsumed() + tokensUsed);
    }

    /**
     * The cap that applies to this session: per-session override beats
     * platform default. {@code 0} disables the check (escape valve for
     * tests / paying tenants).
     */
    int effectiveCap(ChatSession session) {
        Integer override = session.getTokensCap();
        if (override != null && override > 0) {
            return override;
        }
        return aiProperties.getChat().getSessionTokenCap();
    }

    private void rolloverIfWindowExpired(ChatSession session) {
        Instant start = session.getTokensWindowStart();
        if (start == null) {
            return;
        }
        Duration window = Duration.ofHours(
            Math.max(1, aiProperties.getChat().getSessionTokenWindowHours()));
        if (Duration.between(start, Instant.now()).compareTo(window) >= 0) {
            session.setTokensConsumed(0);
            session.setTokensWindowStart(Instant.now());
        }
    }

    private int secondsUntilWindowEnds(ChatSession session) {
        Instant start = session.getTokensWindowStart();
        if (start == null) {
            // Edge: cap met but window never started. Suggest a 60s
            // retry — the next call will rollover.
            return 60;
        }
        Duration window = Duration.ofHours(
            Math.max(1, aiProperties.getChat().getSessionTokenWindowHours()));
        Instant end = start.plus(window);
        long sec = Duration.between(Instant.now(), end).getSeconds();
        return (int) Math.max(60L, sec);
    }
}
