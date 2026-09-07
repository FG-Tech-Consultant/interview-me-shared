package com.interviewme.dto.certification;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record CreateCertificationRequest(
    @NotBlank(message = "Name is required")
    @Size(max = 255, message = "Name must not exceed 255 characters")
    String name,

    @Size(max = 255, message = "Issuing organization must not exceed 255 characters")
    String issuingOrganization,

    LocalDate issueDate,

    LocalDate expiryDate,

    @Size(max = 512, message = "Credential URL must not exceed 512 characters")
    String credentialUrl,

    String visibility
) {
}
