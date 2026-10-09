package com.interviewme.security.oauth2;

import org.junit.jupiter.api.Tag;
import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.OAuth2Authorization;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 017 AC-3: authorization code is single-use; replay throws. */
@Tag("docker")
class AuthorizationCodeServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired private AuthorizationCodeService service;
    @Autowired private PkceService pkceService;

    @Test
    void exchange_happyPath_consumesCode() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = pkceService.computeChallenge(verifier);
        String code = service.issue(
            7L, 99L, "test-client", "profile:read",
            "http://127.0.0.1:54321/callback",
            challenge, "S256", "state-xyz");

        OAuth2Authorization auth = service.exchange(code, verifier,
            "http://127.0.0.1:54321/callback", "test-client");
        assertThat(auth.getAuthorizationCodeConsumedAt()).isNotNull();
        assertThat(auth.getUserId()).isEqualTo(99L);
    }

    @Test
    void exchange_replay_throws() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = pkceService.computeChallenge(verifier);
        String code = service.issue(
            7L, 99L, "test-client", "profile:read",
            "http://127.0.0.1:54321/callback",
            challenge, "S256", "state-xyz");

        service.exchange(code, verifier, "http://127.0.0.1:54321/callback", "test-client");
        assertThatThrownBy(() -> service.exchange(code, verifier,
            "http://127.0.0.1:54321/callback", "test-client"))
            .isInstanceOf(OAuth2InvalidGrantException.class)
            .hasMessageContaining("already used");
    }

    @Test
    void exchange_redirectMismatch_throws() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = pkceService.computeChallenge(verifier);
        String code = service.issue(
            7L, 99L, "test-client", "profile:read",
            "http://127.0.0.1:54321/callback",
            challenge, "S256", "state-xyz");

        assertThatThrownBy(() -> service.exchange(code, verifier,
            "http://127.0.0.1:99999/callback", "test-client"))
            .isInstanceOf(OAuth2InvalidGrantException.class)
            .hasMessageContaining("redirect_uri");
    }

    @Test
    void exchange_clientMismatch_throws() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = pkceService.computeChallenge(verifier);
        String code = service.issue(
            7L, 99L, "test-client", "profile:read",
            "http://127.0.0.1:54321/callback",
            challenge, "S256", "state-xyz");

        assertThatThrownBy(() -> service.exchange(code, verifier,
            "http://127.0.0.1:54321/callback", "different-client"))
            .isInstanceOf(OAuth2InvalidGrantException.class);
    }

    @Test
    void exchange_pkceVerifierMismatch_throws() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = pkceService.computeChallenge(verifier);
        String code = service.issue(
            7L, 99L, "test-client", "profile:read",
            "http://127.0.0.1:54321/callback",
            challenge, "S256", "state-xyz");

        String wrongVerifier = "ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ";
        assertThatThrownBy(() -> service.exchange(code, wrongVerifier,
            "http://127.0.0.1:54321/callback", "test-client"))
            .isInstanceOf(OAuth2InvalidGrantException.class);
    }
}
