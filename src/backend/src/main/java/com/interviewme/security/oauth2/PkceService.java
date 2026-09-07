package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.exception.OAuth2InvalidRequestException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * RFC 7636 PKCE verification. ONLY S256 is accepted — `plain` is rejected
 * per OAuth 2.0 Security BCP §2.1.1 (spec 017 R-2).
 */
@Service
public class PkceService {

    public static final String METHOD_S256 = "S256";

    /**
     * Verifies the presented code_verifier matches the stored code_challenge.
     * Throws OAuth2InvalidGrantException on mismatch (RFC 6749 §5.2).
     * Throws OAuth2InvalidRequestException if method is not S256.
     */
    public void verify(String codeVerifier, String codeChallenge, String codeChallengeMethod) {
        if (codeVerifier == null || codeVerifier.isBlank()) {
            throw new OAuth2InvalidRequestException("code_verifier is required for PKCE");
        }
        if (codeChallenge == null || codeChallenge.isBlank()) {
            throw new OAuth2InvalidGrantException("Authorization code was not issued with PKCE");
        }
        if (!METHOD_S256.equals(codeChallengeMethod)) {
            // OAuth 2.0 Security BCP §2.1.1 — plain is forbidden.
            throw new OAuth2InvalidRequestException(
                "code_challenge_method must be S256 (plain is not supported)");
        }
        // RFC 7636 §4.1: verifier MUST be 43-128 chars from [A-Z][a-z][0-9]-._~
        int len = codeVerifier.length();
        if (len < 43 || len > 128) {
            throw new OAuth2InvalidRequestException(
                "code_verifier length must be 43-128 characters (RFC 7636 §4.1)");
        }
        String computed = computeChallenge(codeVerifier);
        if (!constantTimeEquals(computed, codeChallenge)) {
            throw new OAuth2InvalidGrantException("code_verifier does not match code_challenge");
        }
    }

    /** Computes the S256 challenge: base64url(SHA-256(verifier)). */
    public String computeChallenge(String codeVerifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandatory in every JDK — should never happen.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }
}
