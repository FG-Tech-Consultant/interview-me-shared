package com.interviewme.common.dto;

import com.interviewme.common.util.CpfValid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    String email,

    @NotBlank(message = "Password is required")
    @Size(min = 8, message = "Password must be at least 8 characters")
    String password,

    @NotBlank(message = "Tenant name is required")
    String tenantName,

    /*
     * 2026-05-06 PM feedback #5 — anti-fake-account guard for candidate
     * registration. Accepts formatted ("123.456.789-00") or digits-only
     * ("12345678900"). Service strips formatting before persistence.
     */
    @NotBlank(message = "errors.cpfRequired")
    @Size(min = 11, max = 14, message = "errors.cpfInvalid")
    @CpfValid
    String cpf,

    /**
     * Cloudflare Turnstile token from the widget (PM feedback 2026-05-06 #6).
     * Optional at the DTO level — AuthController enforces presence +
     * verification only when interviewme.security.captcha.enabled=true.
     */
    String turnstileToken,

    /**
     * Spec 039 — explicit acceptance of the Terms of Use + Privacy Policy.
     * MUST be true; the UI checkbox gates submit, but the API enforces it
     * independently so a direct call can't bypass consent. The accepted
     * terms version is stamped server-side (LegalProperties), never sent
     * by the client.
     */
    @NotNull(message = "validation.registration.termsAccepted.required")
    @AssertTrue(message = "validation.registration.termsAccepted.required")
    Boolean termsAccepted,

    /** Spec 039 — client locale hint ("en" | "pt-BR" | "es", Spec 061) recorded on the consent audit row. */
    String locale
) {
    /** Backwards-compat 3-arg ctor (legacy tests, pre-CPF/Turnstile). Implies acceptance. */
    public RegisterRequest(String email, String password, String tenantName) {
        this(email, password, tenantName, null, null, Boolean.TRUE, null);
    }

    /** 4-arg ctor for callers that pass CPF but not turnstileToken. Implies acceptance. */
    public RegisterRequest(String email, String password, String tenantName, String cpf) {
        this(email, password, tenantName, cpf, null, Boolean.TRUE, null);
    }

    /** Pre-spec-039 5-arg canonical shape (email, password, tenantName, cpf, turnstileToken). */
    public RegisterRequest(String email, String password, String tenantName, String cpf, String turnstileToken) {
        this(email, password, tenantName, cpf, turnstileToken, Boolean.TRUE, null);
    }
}
