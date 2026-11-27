package com.interviewme.aichat.resilience;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Spec 053 — provider errors relayed as 2xx content never pass as an answer. */
class LlmResponseGuardTest {

    /** Verbatim shape of the reply shown to a visitor on PROD (2026-10-21 21:50). */
    private static final String SAFEGUARD_ERROR = "API Error: Sonnet 5.5's safeguards flagged this message "
            + "(https://www.anthropic.com/legal/aup). Our intentionally broad safeguards allow us to deliver "
            + "more capabilities faster. Claude Code can't respond to this message with Sonnet 5.5.\n\n"
            + "Details: `[bio]`\n\nRequest ID: req_011Cg";

    @ParameterizedTest
    @ValueSource(strings = {
            SAFEGUARD_ERROR,
            "  API Error: 529 {\"type\":\"overloaded_error\"}",
            "Not logged in · Please run /login",
            "Claude AI usage limit reached|1761091200",
            "Prompt is too long",
            "Credit balance is too low",
            "Execution error",
            "Sorry. Claude Code can't respond to this message with this model."
    })
    void providerErrorsAreRejected(String content) {
        assertThatThrownBy(() -> LlmResponseGuard.check(content))
                .isInstanceOf(LlmErrorResponseException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n"})
    void blankIsRejected(String content) {
        assertThatThrownBy(() -> LlmResponseGuard.check(content))
                .isInstanceOf(LlmErrorResponseException.class);
    }

    @Test
    void nullIsRejected() {
        assertThatThrownBy(() -> LlmResponseGuard.check(null))
                .isInstanceOf(LlmErrorResponseException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Fernando designed the API error-handling layer at InComm, returning RFC 7807 problem details.",
            "Estou aqui para ajudar você a conhecer o perfil profissional deste candidato.",
            "His profile does not mention an API error budget."
    })
    void realAnswersPass(String content) {
        assertThatCode(() -> LlmResponseGuard.check(content)).doesNotThrowAnyException();
    }

    @Test
    void classifiedAsErrorInBody() {
        Throwable thrown = catchThrowable(() -> LlmResponseGuard.check(SAFEGUARD_ERROR));
        assertThat(LlmErrorClassifier.classify(thrown)).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
    }
}
