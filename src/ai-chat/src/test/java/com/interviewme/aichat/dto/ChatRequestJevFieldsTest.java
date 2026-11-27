package com.interviewme.aichat.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 057 Lane D — jevGuard / jevEnforce are operator-only test fields. */
@DisplayName("ChatRequest — Jev test fields")
class ChatRequestJevFieldsTest {

    private static ChatRequest jev(boolean guard, boolean enforce) {
        return new ChatRequest("hello there", null, "vt", null, false, false, null, false, false, false, null,
            guard, enforce);
    }

    @Test
    void jevGuardIsATestField() {
        assertThat(jev(true, false).hasTestFields()).isTrue();
    }

    @Test
    void jevEnforceIsATestField() {
        assertThat(jev(false, true).hasTestFields()).isTrue();
    }

    @Test
    void plainRequestHasNoTestFields() {
        assertThat(jev(false, false).hasTestFields()).isFalse();
        assertThat(new ChatRequest("hello there", null, null).hasTestFields()).isFalse();
    }

    @Test
    void visitorOnlyDropsBoth() {
        ChatRequest v = jev(true, true).visitorOnly();
        assertThat(v.jevGuard()).isFalse();
        assertThat(v.jevEnforce()).isFalse();
        assertThat(v.message()).isEqualTo("hello there");
        assertThat(v.visitorToken()).isEqualTo("vt");
    }

    @Test
    void preJevCompatConstructorDefaultsToOff() {
        ChatRequest r = new ChatRequest("hello there", null, null, null, true, false, null, false, false, false, null);
        assertThat(r.jevGuard()).isFalse();
        assertThat(r.jevEnforce()).isFalse();
    }
}
