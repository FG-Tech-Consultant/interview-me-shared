package com.interviewme.dto.publicapi;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Full PII projection for the public API <code>candidates:read</code> endpoint.
 * Returned only after a wallet debit (<code>RefType.CONTACT_REVEAL</code>) — see
 * {@link com.interviewme.service.PublicApiService#getCandidate}.
 *
 * <p>{@code walletBalanceAfter} (ADR-007 EP-7) is populated whenever a debit
 * occurred on this request and is omitted from the JSON when null. External
 * MCP agents surface this back to the user as transparency ("debited 10 coins,
 * balance now 240").
 */
public record PublicApiCandidateDetailResponse(
    Long id,
    String fullName,
    String headline,
    String summary,
    String location,
    List<String> languages,
    Map<String, String> professionalLinks,
    String email,
    String photoUrl,
    @JsonInclude(JsonInclude.Include.NON_NULL) Long walletBalanceAfter
) {}
