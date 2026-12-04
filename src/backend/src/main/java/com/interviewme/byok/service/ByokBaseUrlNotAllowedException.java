package com.interviewme.byok.service;

/**
 * Rejected {@code customBaseUrl} for {@code provider=custom-openai}. Mapped to
 * HTTP 400 by the global exception handler, on both save and test-connection.
 */
public class ByokBaseUrlNotAllowedException extends IllegalArgumentException {
    public ByokBaseUrlNotAllowedException(String message) {
        super(message);
    }
}
