package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Wave 25 (spec 017) — user consent records keyed by (user_id, client_id).
 * UNIQUE(user_id, client_id) — re-grants UPDATE rather than INSERT.
 * expires_at is set when the user picks "Remember for 30 days" (Q2 lean).
 */
@Entity
@Table(name = "oauth2_authorization_consent")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2AuthorizationConsent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "scopes", nullable = false, columnDefinition = "TEXT")
    private String scopes;

    /** Wave 21 placeholder column — kept for compatibility. */
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "granted_at")
    private OffsetDateTime grantedAt;

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
        if (grantedAt == null) {
            grantedAt = createdAt;
        }
    }
}
