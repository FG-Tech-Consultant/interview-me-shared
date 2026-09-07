package com.interviewme.dto.publicapi;

import java.util.List;

/**
 * Masked candidate projection for the public API <code>candidates:search</code>
 * endpoint. PII (full name, email, photo, summary, professional links) is
 * intentionally omitted — recruiters obtain full detail by hitting
 * <code>candidates:read</code> on a specific id, which debits the wallet.
 */
public record PublicApiCandidateResponse(
    Long id,
    String headline,
    List<String> skills,
    String seniority,
    String locationCountry,
    Double matchScore
) {}
