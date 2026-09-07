package com.interviewme.exception;

/**
 * Thrown when an authorization_code or refresh_token grant fails verification:
 * code expired/consumed, code_verifier mismatch, refresh token revoked or
 * reuse-detected. RFC 6749 §5.2 maps this to 400 invalid_grant.
 */
public class OAuth2InvalidGrantException extends RuntimeException {
    public OAuth2InvalidGrantException(String message) {
        super(message);
    }
}
