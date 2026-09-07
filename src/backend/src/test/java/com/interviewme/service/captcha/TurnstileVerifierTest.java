package com.interviewme.service.captcha;

import com.interviewme.config.CaptchaProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TurnstileVerifier} — stubbed, never hits real Cloudflare.
 * PM feedback 2026-05-06 item #6.
 */
class TurnstileVerifierTest {

    private CaptchaProperties properties;
    private RestTemplate restTemplate;
    private TurnstileVerifier verifier;

    @BeforeEach
    void setUp() {
        properties = new CaptchaProperties();
        properties.setEnabled(true);
        properties.setSecret("test-secret");
        properties.setVerifyUrl("https://challenges.cloudflare.com/turnstile/v0/siteverify");
        restTemplate = mock(RestTemplate.class);
        verifier = new TurnstileVerifier(properties, restTemplate);
    }

    @Test
    void disabled_short_circuits_to_true_without_calling_cloudflare() {
        properties.setEnabled(false);
        boolean ok = verifier.verify(null, null);
        assertThat(ok).isTrue();
        verify(restTemplate, never()).postForEntity(any(String.class), any(), any());
    }

    @Test
    void missing_token_rejected() {
        boolean ok = verifier.verify("   ", "1.2.3.4");
        assertThat(ok).isFalse();
        verify(restTemplate, never()).postForEntity(any(String.class), any(), any());
    }

    @Test
    void missing_secret_rejected_with_misconfig_log() {
        properties.setSecret("");
        boolean ok = verifier.verify("any-token", "1.2.3.4");
        assertThat(ok).isFalse();
        verify(restTemplate, never()).postForEntity(any(String.class), any(), any());
    }

    @Test
    void cloudflare_success_true_returns_true() {
        ResponseEntity<Map> resp = new ResponseEntity<>(Map.of("success", true), HttpStatus.OK);
        when(restTemplate.postForEntity(eq(properties.getVerifyUrl()), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(resp);

        boolean ok = verifier.verify("good-token", "1.2.3.4");
        assertThat(ok).isTrue();
    }

    @Test
    void cloudflare_success_false_returns_false() {
        ResponseEntity<Map> resp = new ResponseEntity<>(
                Map.of("success", false, "error-codes", java.util.List.of("invalid-input-response")),
                HttpStatus.OK);
        when(restTemplate.postForEntity(eq(properties.getVerifyUrl()), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(resp);

        boolean ok = verifier.verify("expired-token", "1.2.3.4");
        assertThat(ok).isFalse();
    }

    @Test
    void cloudflare_empty_body_returns_false() {
        ResponseEntity<Map> resp = new ResponseEntity<>(null, HttpStatus.OK);
        when(restTemplate.postForEntity(eq(properties.getVerifyUrl()), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(resp);

        boolean ok = verifier.verify("token", null);
        assertThat(ok).isFalse();
    }

    @Test
    void cloudflare_network_error_fails_closed() {
        when(restTemplate.postForEntity(eq(properties.getVerifyUrl()), any(HttpEntity.class), eq(Map.class)))
                .thenThrow(new RestClientException("connect timeout"));

        boolean ok = verifier.verify("token", "1.2.3.4");
        assertThat(ok).isFalse();
    }

    @Test
    void verifier_holds_reference_to_injected_collaborators() {
        // Sanity check: confirm both deps are wired (defensive — the constructor
        // is the only injection path and Lombok is not in play here).
        assertThat(ReflectionTestUtils.getField(verifier, "properties")).isSameAs(properties);
        assertThat(ReflectionTestUtils.getField(verifier, "restTemplate")).isSameAs(restTemplate);
    }
}
