package com.interviewme.aichat.testharness;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 037 — header parsing rules for {@link FakeLlmBehavior#fromHeader} +
 * {@link FakeLlmBehavior#isKnown}. Defends against AC-11 (unknown values
 * fall back to OK with a WARN; never throw).
 */
class FakeLlmBehaviorTest {

    @Test
    void fromHeader_acceptsAllFiveCanonicalLowerCase() {
        assertThat(FakeLlmBehavior.fromHeader("ok")).isEqualTo(FakeLlmBehavior.OK);
        assertThat(FakeLlmBehavior.fromHeader("unavailable")).isEqualTo(FakeLlmBehavior.UNAVAILABLE);
        assertThat(FakeLlmBehavior.fromHeader("timeout")).isEqualTo(FakeLlmBehavior.TIMEOUT);
        assertThat(FakeLlmBehavior.fromHeader("garbage")).isEqualTo(FakeLlmBehavior.GARBAGE);
        assertThat(FakeLlmBehavior.fromHeader("slow")).isEqualTo(FakeLlmBehavior.SLOW);
    }

    @Test
    void fromHeader_caseInsensitive_andTrimsWhitespace() {
        assertThat(FakeLlmBehavior.fromHeader("OK")).isEqualTo(FakeLlmBehavior.OK);
        assertThat(FakeLlmBehavior.fromHeader("UnAvAiLaBlE")).isEqualTo(FakeLlmBehavior.UNAVAILABLE);
        assertThat(FakeLlmBehavior.fromHeader("  garbage  ")).isEqualTo(FakeLlmBehavior.GARBAGE);
    }

    @Test
    void fromHeader_nullOrBlank_returnsOk() {
        assertThat(FakeLlmBehavior.fromHeader(null)).isEqualTo(FakeLlmBehavior.OK);
        assertThat(FakeLlmBehavior.fromHeader("")).isEqualTo(FakeLlmBehavior.OK);
        assertThat(FakeLlmBehavior.fromHeader("   ")).isEqualTo(FakeLlmBehavior.OK);
    }

    @Test
    void fromHeader_unknownValue_returnsOk_doesNotThrow() {
        assertThat(FakeLlmBehavior.fromHeader("explode")).isEqualTo(FakeLlmBehavior.OK);
        assertThat(FakeLlmBehavior.fromHeader("anything-else")).isEqualTo(FakeLlmBehavior.OK);
    }

    @Test
    void isKnown_accuratelyDistinguishesKnownVsUnknown() {
        assertThat(FakeLlmBehavior.isKnown("ok")).isTrue();
        assertThat(FakeLlmBehavior.isKnown("OK")).isTrue();
        assertThat(FakeLlmBehavior.isKnown("slow")).isTrue();
        assertThat(FakeLlmBehavior.isKnown("explode")).isFalse();
        assertThat(FakeLlmBehavior.isKnown(null)).isFalse();
        assertThat(FakeLlmBehavior.isKnown("")).isFalse();
    }
}
