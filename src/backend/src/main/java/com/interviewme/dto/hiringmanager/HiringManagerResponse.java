package com.interviewme.dto.hiringmanager;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Wave 33 / Spec 030 — Admin-view response. Includes audit timestamps and
 * companyId for round-trip back to the form. Public consumers must use
 * {@link PublicHiringManagerResponse} which strips internal fields.
 */
public record HiringManagerResponse(
    Long id,
    String name,
    String slug,
    String photoUrl,
    String bioMd,
    String role,
    Short yearsInCompany,
    List<String> techStack,
    Map<String, String> links,
    Boolean acceptsDirectMessages,
    Long companyId,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
