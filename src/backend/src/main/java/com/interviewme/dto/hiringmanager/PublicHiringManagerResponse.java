package com.interviewme.dto.hiringmanager;

import java.util.List;
import java.util.Map;

/**
 * Wave 33 / Spec 030 — Public-facing HM response.
 *
 * <p>Privacy-by-default: never includes {@code tenantId}, {@code userId},
 * audit timestamps, or any internal IDs. The {@code acceptsDirectMessages}
 * flag is included so the frontend can decide whether to render the
 * "Chat with hiring manager" CTA — the flag itself is not displayed.
 *
 * <p>{@code company} carries the minimal display fields the public HM page
 * needs (slug for backlinks, name, logo, brand color for theme deep-render).
 *
 * <p>{@code openJobs} is filtered server-side to ACTIVE non-deleted jobs
 * owned by this HM in the same tenant — see
 * {@code JobPostingRepository.findByHiringManagerIdAndTenantId...}.
 */
public record PublicHiringManagerResponse(
    String name,
    String slug,
    String photoUrl,
    String bioMd,
    String role,
    Short yearsInCompany,
    List<String> techStack,
    Map<String, String> links,
    Boolean acceptsDirectMessages,
    CompanyPreview company,
    List<OpenJobPreview> openJobs
) {

    public record CompanyPreview(
        String slug,
        String name,
        String logoUrl,
        String brandColor
    ) {}

    public record OpenJobPreview(
        String slug,
        String companySlug,
        String title,
        String location,
        String workModel
    ) {}
}
