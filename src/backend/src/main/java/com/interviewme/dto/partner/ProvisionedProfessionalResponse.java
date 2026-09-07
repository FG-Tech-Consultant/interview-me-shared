package com.interviewme.dto.partner;

/**
 * Spec 041 — result of provisioning. {@code claimUrl} is a one-time link the
 * professional uses to set a password + accept the Terms/Privacy and take over
 * the account. The profile stays private until claimed.
 */
public record ProvisionedProfessionalResponse(
    Long professionalId,
    String slug,
    String status,
    String claimUrl
) {}
