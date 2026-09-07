package com.interviewme.exception;

/**
 * Thrown when a token endpoint receives a {@code grant_type} this server does
 * not support. RFC 6749 §5.2 maps this to 400 with body
 * {@code {"error": "unsupported_grant_type"}}.
 */
public class OAuth2UnsupportedGrantTypeException extends RuntimeException {
    public OAuth2UnsupportedGrantTypeException(String message) {
        super(message);
    }
}
