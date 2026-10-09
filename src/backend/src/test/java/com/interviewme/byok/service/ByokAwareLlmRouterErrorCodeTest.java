package com.interviewme.byok.service;

import com.interviewme.aichat.exception.LlmUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 C-006 — BYOK error codes come from LlmErrorCategory, walking the cause chain. */
class ByokAwareLlmRouterErrorCodeTest {

    private static RuntimeException wrapped(Throwable cause) {
        return new LlmUnavailableException("AI service temporarily unavailable", cause);
    }

    @Test
    void mapsCategoriesToUiCodes() {
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpClientErrorException.create(
                HttpStatus.UNAUTHORIZED, "Unauthorized", null, null, null)))).isEqualTo("INVALID_API_KEY");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpClientErrorException.create(
                HttpStatus.FORBIDDEN, "Forbidden", null, null, null)))).isEqualTo("INVALID_API_KEY");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpClientErrorException.create(
                HttpStatus.NOT_FOUND, "Not Found", null, null, null)))).isEqualTo("MODEL_NOT_FOUND");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS, "Too Many", null, null, null)))).isEqualTo("RATE_LIMITED");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpServerErrorException.create(
                HttpStatus.BAD_GATEWAY, "Bad Gateway", null, null, null)))).isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(new ResourceAccessException("timeout"))))
                .isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ByokAwareLlmRouter.mapErrorCode(new IllegalArgumentException("Unknown BYOK provider: x")))
                .isEqualTo("PROVIDER_UNREACHABLE");
    }
}
