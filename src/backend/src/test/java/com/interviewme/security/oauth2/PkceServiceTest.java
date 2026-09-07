package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.exception.OAuth2InvalidRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wave 25 (spec 017) PKCE verification — RFC 7636 §4.4 + OAuth 2.0 Security
 * BCP §2.1.1 ("plain" rejected). Spec 017 R-2.
 */
class PkceServiceTest {

    private final PkceService service = new PkceService();

    @Test
    void s256_happyPath_verifies() {
        // verifier 43 chars (RFC 7636 §4.1) — base64url of 32 random bytes.
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = service.computeChallenge(verifier);
        service.verify(verifier, challenge, "S256");
    }

    @Test
    void s256_mismatchVerifier_throwsInvalidGrant() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        String challenge = service.computeChallenge(verifier + "X");
        assertThatThrownBy(() -> service.verify(verifier, challenge, "S256"))
            .isInstanceOf(OAuth2InvalidGrantException.class);
    }

    @Test
    void plain_isRejected() {
        String verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        assertThatThrownBy(() -> service.verify(verifier, verifier, "plain"))
            .isInstanceOf(OAuth2InvalidRequestException.class)
            .hasMessageContaining("S256");
    }

    @Test
    void shortVerifier_isRejected() {
        // RFC 7636 §4.1 — minimum 43 chars.
        String tooShort = "abc";
        assertThatThrownBy(() -> service.verify(tooShort, "x", "S256"))
            .isInstanceOf(OAuth2InvalidRequestException.class)
            .hasMessageContaining("43");
    }

    @Test
    void blankVerifier_isRejected() {
        assertThatThrownBy(() -> service.verify("", "challenge", "S256"))
            .isInstanceOf(OAuth2InvalidRequestException.class);
        assertThatThrownBy(() -> service.verify(null, "challenge", "S256"))
            .isInstanceOf(OAuth2InvalidRequestException.class);
    }

    @Test
    void computeChallenge_isStable() {
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        // Known-good vector (RFC 7636 Appendix B verifier yields this challenge):
        String expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
        assertThat(service.computeChallenge(verifier)).isEqualTo(expected);
    }
}
