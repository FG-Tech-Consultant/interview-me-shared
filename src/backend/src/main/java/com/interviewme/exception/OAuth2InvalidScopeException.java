package com.interviewme.exception;

/**
 * Thrown when a client requests an OAuth2 scope wider than what was registered
 * for that client. RFC 6749 §5.2 maps this to a 400 with body
 * {@code {"error": "invalid_scope"}}, NOT a 401.
 */
public class OAuth2InvalidScopeException extends RuntimeException {
    public OAuth2InvalidScopeException(String message) {
        super(message);
    }
}
