package com.interviewme.aichat.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 043 — chars/4 token heuristic for the prompt breakdown. */
class TokenEstimatorTest {

    @Test
    void nullAndBlankAreZero() {
        assertThat(TokenEstimator.estimate(null)).isZero();
        assertThat(TokenEstimator.estimate("")).isZero();
        assertThat(TokenEstimator.estimate("   ")).isZero();
    }

    @Test
    void roughlyFourCharsPerToken() {
        assertThat(TokenEstimator.estimate("abcd")).isEqualTo(1);
        assertThat(TokenEstimator.estimate("abcde")).isEqualTo(2); // ceil(5/4)
        assertThat(TokenEstimator.estimate("a".repeat(400))).isEqualTo(100);
    }
}
