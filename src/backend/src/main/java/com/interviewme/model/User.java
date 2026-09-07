package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
@FilterDef(name = "tenantFilter", parameters = @ParamDef(name = "tenantId", type = Long.class))
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class User implements UserDetails {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(nullable = false, unique = true)
    private String email;

    // Nullable since Wave 26 (spec 018): Google-only users have no local password.
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(nullable = false, length = 20)
    private String role = "USER";

    @Column(name = "searchable_by_recruiters", nullable = false)
    private Boolean searchableByRecruiters = false;

    // Wave 26 (spec 018): Google `sub` claim. Nullable; uniqueness enforced
    // by partial unique index `idx_users_google_subject_id` (DB layer).
    @Column(name = "google_subject_id", length = 64)
    private String googleSubjectId;

    // 2026-05-06 PM feedback #5: Brazilian CPF (anti-fake-account guard,
    // candidate registration). Nullable for legacy users / non-Brazilian
    // / company-admin paths; uniqueness enforced by partial unique index
    // `idx_users_cpf` at the DB layer. Persisted as digits-only (11
    // chars). LGPD: never expose on public surfaces; admin paths only.
    @Column(name = "cpf", length = 14)
    private String cpf;

    // Spec 041 — Partner Provisioning API. A partner system may provision an
    // account on the professional's behalf; the account stays in a claimable
    // state until the professional confirms via a one-time claim token. All
    // nullable — only populated on partner-provisioned accounts.
    @Column(name = "provisioned_by_client_id", length = 64)
    private String provisionedByClientId;

    @Column(name = "claim_token_hash", length = 255)
    private String claimTokenHash;

    @Column(name = "claim_token_expires_at")
    private OffsetDateTime claimTokenExpiresAt;

    @Column(name = "claimed_at")
    private OffsetDateTime claimedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
    }

    // UserDetails implementation
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return Collections.singletonList(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }
}
