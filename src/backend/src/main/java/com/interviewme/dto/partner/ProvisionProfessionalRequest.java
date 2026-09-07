package com.interviewme.dto.partner;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * Spec 041 — a partner system provisions a professional's account. Mirrors the
 * fields of {@code CreateProfileRequest} plus the login e-mail and audit refs.
 * No password (account is unclaimed); no CPF (optional, captured on claim).
 */
public record ProvisionProfessionalRequest(
    @NotBlank @Email @Size(max = 255) String email,
    @NotBlank @Size(max = 255) String fullName,
    @Size(max = 255) String headline,
    @Size(max = 5000) String summary,
    @Size(max = 255) String location,
    List<String> languages,
    Map<String, String> professionalLinks,
    /** The partner's own id for this person (e.g. mini-mentor menteeId) — audit only. */
    @Size(max = 255) String externalRef,
    /** BCP-47 locale for the account + consent record; defaults to "en". */
    @Size(max = 10) String locale
) {}
