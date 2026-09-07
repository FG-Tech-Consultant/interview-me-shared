package com.interviewme.auth.google.dto;

import java.time.OffsetDateTime;

/**
 * Wave 26 (spec 018) — DTO for {@code GET /api/v1/me/identities}.
 *
 * <p>v1 only models Google. When we add Microsoft / GitHub a separate
 * iteration extracts a {@code user_identity} table; until then, column-on-User
 * + this DTO is sufficient.
 */
public record LinkedIdentityResponse(
    String provider,
    boolean linked,
    String subjectMasked,
    OffsetDateTime linkedAt
) {}
