package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.OffsetDateTime;

@Entity
@Table(name = "oauth2_registered_client")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2ApiClient {

    public static final String TYPE_CONFIDENTIAL = "confidential";
    public static final String TYPE_PUBLIC = "public";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "created_by_user_id", nullable = false)
    private Long createdByUserId;

    @Column(name = "client_id", nullable = false, unique = true, length = 120)
    private String clientId;

    @ToString.Exclude
    @Column(name = "client_secret_hash", length = 255)
    private String clientSecretHash;

    @Column(name = "client_name", nullable = false, length = 160)
    private String clientName;

    @Column(name = "scopes", nullable = false, columnDefinition = "TEXT")
    private String scopes;

    @Column(name = "grant_types", nullable = false, length = 255)
    private String grantTypes = "client_credentials";

    @Column(name = "redirect_uris", columnDefinition = "TEXT")
    private String redirectUris;

    @Column(name = "client_type", nullable = false, length = 16)
    private String clientType = TYPE_CONFIDENTIAL;

    @Column(name = "requires_pkce", nullable = false)
    private boolean requiresPkce = false;

    @Column(name = "auto_grant_consent", nullable = false)
    private boolean autoGrantConsent = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "last_used_at")
    private OffsetDateTime lastUsedAt;

    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
    }

    public boolean isPublicClient() {
        return TYPE_PUBLIC.equals(clientType);
    }
}
