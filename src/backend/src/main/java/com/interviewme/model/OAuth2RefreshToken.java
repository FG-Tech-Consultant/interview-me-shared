package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Wave 25 (spec 017) — refresh-token bookkeeping. Plaintext is NEVER stored;
 * only SHA-256 base64url hash. Rotation marks rows revoked_at=now reason='rotated';
 * reuse of a rotated token revokes the entire family (RFC 6819 §5.2.2.3).
 */
@Entity
@Table(name = "oauth2_refresh_token")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2RefreshToken {

    public static final String REASON_ROTATED = "rotated";
    public static final String REASON_REUSE_DETECTED = "reuse_detected";
    public static final String REASON_USER_REVOKED = "user_revoked";
    public static final String REASON_FAMILY_REVOKED = "family_revoked";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_hash", nullable = false, unique = true, length = 128)
    private String tokenHash;

    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    @Column(name = "parent_token_hash", length = 128)
    private String parentTokenHash;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;

    @Column(name = "scopes", nullable = false, columnDefinition = "TEXT")
    private String scopes;

    @Column(name = "issued_at", nullable = false)
    private OffsetDateTime issuedAt;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @Column(name = "revoked_reason", length = 32)
    private String revokedReason;

    public boolean isActive() {
        return revokedAt == null && expiresAt.isAfter(OffsetDateTime.now());
    }

    public boolean wasRotated() {
        return REASON_ROTATED.equals(revokedReason);
    }
}
