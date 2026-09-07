package com.interviewme.dto.job;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

/**
 * Spec 040 — {@code visitorToken} is a client-minted token identifying the
 * anonymous JobFit visitor; the explicit consent gate records acceptance
 * against it, and {@code /chat} requires that consent before responding.
 * Null on the authenticated fit-from-profile path (covered by REGISTRATION
 * consent) and on legacy 2-arg construction.
 */
public record JobFitChatRequest(
    @NotBlank String message,
    UUID sessionToken,
    String visitorToken
) {
    /** Back-compat 2-arg constructor for programmatic callers (fit-from-profile, tests). */
    public JobFitChatRequest(String message, UUID sessionToken) {
        this(message, sessionToken, null);
    }
}
