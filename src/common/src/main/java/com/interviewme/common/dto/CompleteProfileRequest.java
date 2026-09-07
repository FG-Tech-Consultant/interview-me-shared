package com.interviewme.common.dto;

import com.interviewme.common.util.CpfValid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 2026-05-06 PM feedback #5 (gap A) — payload for the post-signup CPF
 * capture gate. Mirrors the {@code cpf} portion of {@link RegisterRequest}
 * so the validation rules and i18n keys stay aligned with the email/password
 * registration path.
 *
 * <p>Used by candidates who reached the app via Google OAuth (no CPF was
 * captured at signup) and any legacy USER row whose {@code cpf} column is
 * still null. COMPANY_ADMIN accounts never see this gate — the field
 * doesn't apply to them.
 *
 * <p>LGPD: the CPF flows through this DTO once and is then persisted as
 * digits-only on {@code users.cpf}; never log the raw value.
 */
public record CompleteProfileRequest(
        @NotBlank(message = "errors.cpfRequired")
        @Size(min = 11, max = 14, message = "errors.cpfInvalid")
        @CpfValid
        String cpf
) {}
