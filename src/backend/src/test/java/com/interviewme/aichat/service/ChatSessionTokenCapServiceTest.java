package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.ChatSessionTokenCapExceededException;
import com.interviewme.aichat.model.ChatSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — unit coverage for the
 * per-session token cap service. Pure JUnit; no Spring context.
 */
class ChatSessionTokenCapServiceTest {

    private AiProperties props;
    private ChatSessionTokenCapService service;

    @BeforeEach
    void setUp() {
        props = new AiProperties();
        props.getChat().setSessionTokenCap(1000);
        props.getChat().setSessionTokenWindowHours(24);
        service = new ChatSessionTokenCapService(props);
    }

    @Test
    void enforceBefore_underCap_passes() {
        ChatSession s = sessionWith(500, Instant.now());
        service.enforceBefore(s);
        // No throw.
    }

    @Test
    void enforceBefore_atCap_throws() {
        ChatSession s = sessionWith(1000, Instant.now());
        assertThatThrownBy(() -> service.enforceBefore(s))
            .isInstanceOf(ChatSessionTokenCapExceededException.class)
            .matches(t -> ((ChatSessionTokenCapExceededException) t).getTokensConsumed() == 1000)
            .matches(t -> ((ChatSessionTokenCapExceededException) t).getTokensCap() == 1000);
    }

    @Test
    void enforceBefore_overCap_throws() {
        ChatSession s = sessionWith(1500, Instant.now());
        assertThatThrownBy(() -> service.enforceBefore(s))
            .isInstanceOf(ChatSessionTokenCapExceededException.class);
    }

    @Test
    void enforceBefore_overCapButWindowExpired_resetsAndPasses() {
        // Window started 25h ago — should auto-reset before the check.
        ChatSession s = sessionWith(1500, Instant.now().minus(25, ChronoUnit.HOURS));

        service.enforceBefore(s);

        assertThat(s.getTokensConsumed()).isZero();
        assertThat(s.getTokensWindowStart()).isAfter(Instant.now().minusSeconds(5));
    }

    @Test
    void enforceBefore_perSessionOverride_beatsDefault() {
        // Default 1000, but this session was bumped to 5000 — under cap.
        ChatSession s = sessionWith(2500, Instant.now());
        s.setTokensCap(5000);

        service.enforceBefore(s);
        // No throw.
    }

    @Test
    void enforceBefore_perSessionOverride_lowerThanDefault_throws() {
        // Default 1000, but this session is capped at 500.
        ChatSession s = sessionWith(600, Instant.now());
        s.setTokensCap(500);

        assertThatThrownBy(() -> service.enforceBefore(s))
            .isInstanceOf(ChatSessionTokenCapExceededException.class);
    }

    @Test
    void recordAfter_incrementsConsumedAndStartsWindow() {
        ChatSession s = new ChatSession();
        assertThat(s.getTokensWindowStart()).isNull();

        service.recordAfter(s, 250);

        assertThat(s.getTokensConsumed()).isEqualTo(250);
        assertThat(s.getTokensWindowStart()).isNotNull();
    }

    @Test
    void recordAfter_accumulatesWithinWindow() {
        ChatSession s = sessionWith(400, Instant.now());

        service.recordAfter(s, 100);
        service.recordAfter(s, 50);

        assertThat(s.getTokensConsumed()).isEqualTo(550);
    }

    @Test
    void recordAfter_resetsAfterWindowExpired() {
        ChatSession s = sessionWith(900, Instant.now().minus(25, ChronoUnit.HOURS));

        // First recordAfter triggers rollover then adds the new amount.
        service.recordAfter(s, 100);

        assertThat(s.getTokensConsumed()).isEqualTo(100);
    }

    @Test
    void recordAfter_zeroOrNegative_isNoOp() {
        ChatSession s = sessionWith(100, Instant.now());
        service.recordAfter(s, 0);
        service.recordAfter(s, -5);
        assertThat(s.getTokensConsumed()).isEqualTo(100);
    }

    private static ChatSession sessionWith(int consumed, Instant windowStart) {
        ChatSession s = new ChatSession();
        s.setTokensConsumed(consumed);
        s.setTokensWindowStart(windowStart);
        return s;
    }
}
