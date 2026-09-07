package com.interviewme.security.jwk;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.OffsetDateTime;

/**
 * Persisted RSA signing key used by the OAuth2 token endpoint.
 *
 * <p>Three lifecycle states (see ADR-003):
 * <ul>
 *   <li>{@code ACTIVE} — used to sign newly issued tokens. Exactly one
 *       row at a time (enforced by partial unique index).</li>
 *   <li>{@code PREVIOUS} — no longer signs new tokens but is still
 *       advertised in JWKS so already-issued tokens validate during the
 *       14-day overlap window.</li>
 *   <li>{@code RETIRED} — removed from JWKS, kept only for forensics.</li>
 * </ul>
 *
 * <p>The private key is never stored cleartext. {@link #privateKeyEnvelope}
 * holds AES-256-GCM ciphertext with the auth tag appended; {@link #iv} is
 * the random 12-byte IV; {@link #aad} is the kid bytes used as Additional
 * Authenticated Data so cross-row swaps fail integrity checks.
 */
@Entity
@Table(name = "oauth2_signing_key")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2SigningKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "kid", nullable = false, unique = true, length = 64)
    private String kid;

    @Column(name = "algorithm", nullable = false, length = 16)
    private String algorithm = "RS256";

    @Column(name = "public_key_pem", nullable = false, columnDefinition = "TEXT")
    private String publicKeyPem;

    @ToString.Exclude
    @Column(name = "private_key_envelope", nullable = false)
    private byte[] privateKeyEnvelope;

    @ToString.Exclude
    @Column(name = "iv", nullable = false)
    private byte[] iv;

    @ToString.Exclude
    @Column(name = "aad")
    private byte[] aad;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "activated_at")
    private OffsetDateTime activatedAt;

    @Column(name = "retired_at")
    private OffsetDateTime retiredAt;

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_PREVIOUS = "PREVIOUS";
    public static final String STATUS_RETIRED = "RETIRED";
}
