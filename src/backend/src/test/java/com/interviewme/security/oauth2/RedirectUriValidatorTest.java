package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedirectUriValidatorTest {

    private final RedirectUriValidator validator = new RedirectUriValidator();

    @Test
    void exactMatch_passes() {
        validator.validate("https://app.example.com/callback",
            "[\"https://app.example.com/callback\"]");
    }

    @Test
    void portWildcard_onLoopback_passes() {
        validator.validate("http://127.0.0.1:54321/callback",
            "[\"http://127.0.0.1:*/callback\"]");
    }

    @Test
    void portWildcard_onNonLoopback_isRejected() {
        // OAuth 2.0 Security BCP §4.1.1 — wildcards forbidden on public hosts.
        assertThatThrownBy(() -> validator.validate(
            "https://evil.example.com/callback",
            "[\"https://*.example.com/callback\"]"))
            .isInstanceOf(OAuth2InvalidRequestException.class);
    }

    @Test
    void unregisteredUri_isRejected() {
        assertThatThrownBy(() -> validator.validate(
            "https://attacker.com/callback",
            "[\"https://app.example.com/callback\"]"))
            .isInstanceOf(OAuth2InvalidRequestException.class);
    }

    @Test
    void blankPresented_isRejected() {
        assertThatThrownBy(() -> validator.validate(null,
            "[\"https://app.example.com/callback\"]"))
            .isInstanceOf(OAuth2InvalidRequestException.class);
    }

    @Test
    void blankAllowlist_isRejected() {
        assertThatThrownBy(() -> validator.validate(
            "https://app.example.com/callback", ""))
            .isInstanceOf(OAuth2InvalidRequestException.class);
    }
}
