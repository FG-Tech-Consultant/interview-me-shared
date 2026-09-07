package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Wave 25 (spec 017) — authorization_code bookkeeping for PKCE flow.
 * Reuses the Wave 21 oauth2_authorization placeholder table (extended via
 * 20260506031325-extend-oauth2-authorization-for-pkce.xml).
 */
@Entity
@Table(name = "oauth2_authorization")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2Authorization {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;

    @Column(name = "principal_name", nullable = false, length = 255)
    private String principalName;

    @Column(name = "grant_type", nullable = false, length = 80)
    private String grantType;

    @Column(name = "scopes", nullable = false, columnDefinition = "TEXT")
    private String scopes;

    @Column(name = "issued_at", nullable = false)
    private OffsetDateTime issuedAt;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "jti", nullable = false, unique = true, length = 120)
    private String jti;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "state", length = 64)
    private String state;

    @Column(name = "code_challenge", length = 128)
    private String codeChallenge;

    @Column(name = "code_challenge_method", length = 8)
    private String codeChallengeMethod;

    @Column(name = "authorization_code", length = 256, unique = true)
    private String authorizationCode;

    @Column(name = "authorization_code_issued_at")
    private OffsetDateTime authorizationCodeIssuedAt;

    @Column(name = "authorization_code_expires_at")
    private OffsetDateTime authorizationCodeExpiresAt;

    @Column(name = "authorization_code_consumed_at")
    private OffsetDateTime authorizationCodeConsumedAt;

    @Column(name = "redirect_uri", length = 512)
    private String redirectUri;
}
