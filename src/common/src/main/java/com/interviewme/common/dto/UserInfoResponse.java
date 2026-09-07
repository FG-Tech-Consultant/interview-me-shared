package com.interviewme.common.dto;

public record UserInfoResponse(
    Long id,
    String email,
    Long tenantId,
    String role,
    String createdAt,
    /**
     * Wave 26 (spec 018): true if the user has a local password set.
     * Used by the Settings → Linked Identities section to disable the
     * Unlink-Google button (would lock the user out otherwise).
     */
    boolean hasPassword,
    /**
     * 2026-05-06 PM feedback #5 (gap A) — true when the candidate signed
     * up via a path that did not capture a CPF (e.g. Google OAuth) and
     * still needs to provide one before using the rest of the app. False
     * for COMPANY_ADMIN (CPF doesn't apply to them) and for USERs who
     * already have a CPF on file.
     *
     * <p>The frontend route guard ({@code RequireCpf}) consumes this
     * flag and short-circuits to {@code /account/complete-profile} until
     * it flips to false.
     */
    boolean cpfRequired,
    /**
     * 2026-05-07 bug fix — formatted CPF ("123.456.789-00") for the
     * authenticated user, or {@code null} when no CPF is on file.
     *
     * <p>The Profile editor reads its CPF status from this field
     * (authoritative — User row is the source of truth) instead of
     * from {@code ProfileResponse.cpf}, because a user can complete
     * the CPF gate before creating a Profile (Google signup → CPF
     * gate → no Profile yet). In that case {@code GET /api/profiles/me}
     * returns 404 and the editor renders without a {@code Profile}, so
     * the FE used to lose track of the CPF entirely.
     *
     * <p>LGPD: this field only ever carries the AUTHENTICATED user's
     * own CPF — {@code /auth/me} is a self-only endpoint. It is never
     * surfaced on cross-user reads.
     */
    String cpf
) {
    /**
     * Backwards-compatible 7-arg constructor — defaults {@code cpf} to
     * null. Kept so existing test fixtures and any downstream callers
     * that build the DTO directly continue to compile.
     */
    public UserInfoResponse(
        Long id,
        String email,
        Long tenantId,
        String role,
        String createdAt,
        boolean hasPassword,
        boolean cpfRequired
    ) {
        this(id, email, tenantId, role, createdAt, hasPassword, cpfRequired, null);
    }
}
