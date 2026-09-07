package com.interviewme.common.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Spec 041 — a professional claims a partner-provisioned account: sets a
 * password and accepts the Terms/Privacy. The one-time {@code token} came in
 * the provisioning {@code claimUrl}.
 */
public record ClaimRequest(
    @NotBlank String token,
    @NotBlank @Size(min = 8, message = "Password must be at least 8 characters") String password,
    @NotNull @AssertTrue(message = "You must accept the Terms of Use and Privacy Policy") Boolean termsAccepted,
    @Size(max = 10) String locale
) {}
