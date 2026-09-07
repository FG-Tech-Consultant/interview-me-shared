package com.interviewme.aichat.telemetry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 049 — the turn scope is a thread-local, so the only thing that really matters
 * is that it cannot leak. These tests pin the leak-prevention contract.
 */
class LlmUsageContextTest {

    @AfterEach
    void tearDown() {
        LlmUsageContext.clear();
    }

    @Test
    void current_isNullWhenNoScopeOpen() {
        assertThat(LlmUsageContext.current()).isNull();
    }

    @Test
    void open_exposesTheScopeAndCloseRemovesIt() {
        try (LlmUsageContext.Handle ignored = LlmUsageContext.open(42L, "PROFILE", 3)) {
            LlmUsageContext.Scope scope = LlmUsageContext.current();
            assertThat(scope).isNotNull();
            assertThat(scope.chatSessionId()).isEqualTo(42L);
            assertThat(scope.sessionKind()).isEqualTo("PROFILE");
            assertThat(scope.turnIndex()).isEqualTo(3);
        }
        assertThat(LlmUsageContext.current()).isNull();
    }

    @Test
    void close_restoresTheEnclosingScopeInsteadOfClearing() {
        try (LlmUsageContext.Handle outer = LlmUsageContext.open(1L, "JOB", 1)) {
            try (LlmUsageContext.Handle inner = LlmUsageContext.open(2L, "PROFILE", 7)) {
                assertThat(LlmUsageContext.current().chatSessionId()).isEqualTo(2L);
            }
            // The outer attribution must survive the inner scope closing — otherwise a
            // nested scoped call would silently orphan the rest of the turn's events.
            assertThat(LlmUsageContext.current()).isNotNull();
            assertThat(LlmUsageContext.current().chatSessionId()).isEqualTo(1L);
            assertThat(LlmUsageContext.current().turnIndex()).isEqualTo(1);
        }
        assertThat(LlmUsageContext.current()).isNull();
    }

    @Test
    void clear_removesEvenWhenScopesAreStacked() {
        LlmUsageContext.open(1L, "JOB", 1);
        LlmUsageContext.open(2L, "JOB", 2);

        LlmUsageContext.clear();

        assertThat(LlmUsageContext.current()).isNull();
    }

    @Test
    void scopeIsNotVisibleFromAnotherThread() throws Exception {
        try (LlmUsageContext.Handle ignored = LlmUsageContext.open(9L, "PROFILE", 1)) {
            LlmUsageContext.Scope[] seen = new LlmUsageContext.Scope[1];
            Thread other = new Thread(() -> seen[0] = LlmUsageContext.current());
            other.start();
            other.join();

            assertThat(seen[0]).isNull();
        }
    }
}
