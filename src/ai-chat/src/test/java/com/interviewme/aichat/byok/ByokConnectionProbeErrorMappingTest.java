package com.interviewme.aichat.byok;

import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.UnknownHttpStatusCodeException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 C-017 — the probe hands the caller only the three Spring exception types that
 * {@code UserLlmConfigService.testConnection} maps to UI error codes.
 */
class ByokConnectionProbeErrorMappingTest {

    @Test
    void statusInSpringAiMessage_becomesHttpStatusException() {
        RuntimeException unauthorized = ByokConnectionProbe.asHttpException(
                new NonTransientAiException("401 - {\"error\":\"invalid key\"}"));
        assertThat(unauthorized).isInstanceOf(HttpClientErrorException.Unauthorized.class);

        RuntimeException server = ByokConnectionProbe.asHttpException(
                new TransientAiException("503 - unavailable"));
        assertThat(server).isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    void statusExceptionsAndTransportErrors_passThrough() {
        HttpClientErrorException notFound = HttpClientErrorException.create(
                HttpStatus.NOT_FOUND, "not found", null, null, null);
        assertThat(ByokConnectionProbe.asHttpException(notFound)).isSameAs(notFound);

        ResourceAccessException transport = new ResourceAccessException("connection refused");
        assertThat(ByokConnectionProbe.asHttpException(transport)).isSameAs(transport);
    }

    @Test
    void otherWebClientErrors_becomeTransportErrors() {
        RestClientException unreadable = new RestClientException("Error while extracting response");
        RuntimeException mapped = ByokConnectionProbe.asHttpException(unreadable);
        assertThat(mapped).isInstanceOf(ResourceAccessException.class).hasCause(unreadable);

        UnknownHttpStatusCodeException unknown = new UnknownHttpStatusCodeException(599, "odd", null, null, null);
        assertThat(ByokConnectionProbe.asHttpException(unknown)).isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void nonWebClientErrors_areUntouched() {
        IllegalStateException other = new IllegalStateException("boom");
        assertThat(ByokConnectionProbe.asHttpException(other)).isSameAs(other);
    }
}
