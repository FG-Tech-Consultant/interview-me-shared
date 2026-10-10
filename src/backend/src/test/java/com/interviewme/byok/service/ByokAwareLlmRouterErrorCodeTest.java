package com.interviewme.byok.service;

import com.interviewme.aichat.exception.LlmUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Characterization of the BYOK error-code rule (unchanged since before Spec 053): the
 * exception's message plus its DIRECT cause's message are matched as text.
 */
class ByokAwareLlmRouterErrorCodeTest {

    private static RuntimeException wrapped(Throwable cause) {
        return new LlmUnavailableException("AI service temporarily unavailable", cause);
    }

    private static HttpClientErrorException client(HttpStatus status, String text) {
        return HttpClientErrorException.create(status, text, null, null, null);
    }

    @Test
    void mapsByMessageTextOfExceptionAndDirectCause() {
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.UNAUTHORIZED, "Unauthorized"))))
                .isEqualTo("INVALID_API_KEY");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.FORBIDDEN, "Forbidden"))))
                .isEqualTo("INVALID_API_KEY");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.NOT_FOUND, "Not Found"))))
                .isEqualTo("MODEL_NOT_FOUND");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests"))))
                .isEqualTo("RATE_LIMITED");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(HttpServerErrorException.create(
                HttpStatus.BAD_GATEWAY, "Bad Gateway", null, null, null)))).isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(new ResourceAccessException("timeout"))))
                .isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ByokAwareLlmRouter.mapErrorCode(new IllegalArgumentException("Unknown BYOK provider: x")))
                .isEqualTo("PROVIDER_UNREACHABLE");
    }

    @Test
    void otherClientErrorsAreProviderUnreachable() {
        // A 400 is NOT a missing model: it stays PROVIDER_UNREACHABLE.
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.BAD_REQUEST, "Bad Request"))))
                .isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ByokAwareLlmRouter.mapErrorCode(wrapped(client(HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable Entity"))))
                .isEqualTo("PROVIDER_UNREACHABLE");
    }

    @Test
    void onlyTheDirectCauseIsInspected() {
        RuntimeException deep = new LlmUnavailableException("AI service temporarily unavailable",
                new RuntimeException("wrapper", client(HttpStatus.UNAUTHORIZED, "Unauthorized")));
        assertThat(ByokAwareLlmRouter.mapErrorCode(deep)).isEqualTo("PROVIDER_UNREACHABLE");
    }

    @Test
    void messageTextAloneDecides() {
        assertThat(ByokAwareLlmRouter.mapErrorCode(new RuntimeException("model not found")))
                .isEqualTo("MODEL_NOT_FOUND");
        assertThat(ByokAwareLlmRouter.mapErrorCode(new RuntimeException((String) null)))
                .isEqualTo("PROVIDER_UNREACHABLE");
    }
}
