package com.interviewme.config.llmfake;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 037 — proves the {@code @PostConstruct} PROD-bleed guardrail in
 * {@link FakeLlmConfiguration} aborts boot when {@code prod} profile + flag
 * coexist.
 *
 * <p>This is the simplest viable test for AC-2 / AC-3 (boot-fails-fast). A
 * full {@code @SpringBootTest} would cost minutes per case and require real
 * DB wiring; a synthetic {@link MockEnvironment} exercises the same code
 * path the {@link jakarta.annotation.PostConstruct} method runs in PROD.
 *
 * <p><b>R1 mitigation:</b> guardrail proven to throw with prod active; proven
 * silent when prod is NOT active (so DEV boots normally).
 */
class FakeLlmConfigurationGuardrailTest {

    @Test
    void prodProfileActive_andFlagTrue_abortsBoot() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        FakeLlmConfiguration config = new FakeLlmConfiguration(env);

        assertThatThrownBy(config::guardrailAgainstProd)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("prod")
            .hasMessageContaining("gate duplo");
    }

    @Test
    void devProfileActive_andFlagTrue_bootsNormally() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        FakeLlmConfiguration config = new FakeLlmConfiguration(env);

        assertThatCode(config::guardrailAgainstProd).doesNotThrowAnyException();
    }

    @Test
    void noProfileActive_andFlagTrue_bootsNormally() {
        // E.g. integration tests that don't set SPRING_PROFILES_ACTIVE — the
        // guardrail must NOT trip. Only the explicit prod profile is fatal.
        MockEnvironment env = new MockEnvironment();
        FakeLlmConfiguration config = new FakeLlmConfiguration(env);

        assertThatCode(config::guardrailAgainstProd).doesNotThrowAnyException();
    }

    @Test
    void multipleProfilesIncludingProd_stillAbortsBoot() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev", "prod", "e2e");
        FakeLlmConfiguration config = new FakeLlmConfiguration(env);

        assertThatThrownBy(config::guardrailAgainstProd)
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void errorMessage_isGreppableForSmokeAssertions() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        FakeLlmConfiguration config = new FakeLlmConfiguration(env);

        try {
            config.guardrailAgainstProd();
        } catch (IllegalStateException e) {
            // Stable substrings smoke tests / log-grep guardrails depend on:
            assertThat(e.getMessage()).contains("Refusing to start");
            assertThat(e.getMessage()).contains("prod");
            assertThat(e.getMessage()).contains("gate duplo");
        }
    }
}
