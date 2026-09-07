package com.interviewme.dto.certification;

import java.time.Instant;
import java.time.LocalDate;

public record CertificationResponse(
    Long id,
    Long tenantId,
    Long profileId,
    String name,
    String issuingOrganization,
    LocalDate issueDate,
    LocalDate expiryDate,
    String credentialUrl,
    String visibility,
    Instant createdAt,
    Instant updatedAt,
    Long version
) {
}
