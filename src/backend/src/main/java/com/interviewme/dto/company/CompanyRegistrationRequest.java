package com.interviewme.dto.company;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CompanyRegistrationRequest(
    @NotBlank(message = "Company name is required")
    @Size(max = 255)
    String companyName,

    String sector,
    String size,
    String website,
    String country,
    String city,
    String description,

    @NotBlank(message = "Admin name is required")
    @Size(max = 255)
    String adminName,

    @NotBlank(message = "Email is required")
    @Email(message = "Valid email is required")
    String email,

    @NotBlank(message = "Password is required")
    @Size(min = 6, message = "Password must be at least 6 characters")
    String password,

    /**
     * Spec 039 — explicit Terms of Use + Privacy Policy acceptance. Must be
     * true; enforced API-side so a direct call can't bypass consent.
     */
    @NotNull(message = "validation.registration.termsAccepted.required")
    @AssertTrue(message = "validation.registration.termsAccepted.required")
    Boolean termsAccepted,

    /** Spec 039 — client locale hint recorded on the consent audit row. */
    String locale
) {
    /** Pre-spec-039 9-arg shape (legacy tests). Implies acceptance. */
    public CompanyRegistrationRequest(String companyName, String sector, String size, String website,
                                      String country, String city, String description,
                                      String adminName, String email, String password) {
        this(companyName, sector, size, website, country, city, description,
            adminName, email, password, Boolean.TRUE, null);
    }
}
