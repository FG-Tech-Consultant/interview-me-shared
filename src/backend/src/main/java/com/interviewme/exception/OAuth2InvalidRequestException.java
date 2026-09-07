package com.interviewme.exception;

/**
 * Thrown when the OAuth2 request is malformed (missing code_verifier, bad
 * code_challenge_method, missing redirect_uri, etc.). RFC 6749 §5.2 maps this
 * to 400 invalid_request.
 */
public class OAuth2InvalidRequestException extends RuntimeException {
    public OAuth2InvalidRequestException(String message) {
        super(message);
    }
}
