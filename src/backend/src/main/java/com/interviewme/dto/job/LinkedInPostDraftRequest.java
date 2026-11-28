package com.interviewme.dto.job;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Wave 36 / Spec 034 — request body for the LinkedIn post draft generator.
 *
 * <p>Recruiter inputs the recipient {@code contactEmail} and selects style
 * toggles (tone / lengthTarget / language). The {@code jobUrl} is auto-filled
 * client-side from the canonical public URL of the job posting; servers must
 * validate it points back to the same job.
 */
public record LinkedInPostDraftRequest(
    @NotBlank @Email String contactEmail,
    @NotBlank String jobUrl,
    @Pattern(regexp = "professional|casual|direct", message = "tone must be professional, casual, or direct")
    String tone,
    @Pattern(regexp = "80|150|250", message = "lengthTarget must be 80, 150, or 250")
    String lengthTarget,
    @Pattern(regexp = "en|pt-BR|es|bilingual", message = "language must be en, pt-BR, es, or bilingual")
    String language
) {
    public String toneOrDefault() {
        return tone == null || tone.isBlank() ? "professional" : tone;
    }
    public String lengthTargetOrDefault() {
        return lengthTarget == null || lengthTarget.isBlank() ? "150" : lengthTarget;
    }
    public String languageOrDefault() {
        return language == null || language.isBlank() ? "en" : language;
    }
}
