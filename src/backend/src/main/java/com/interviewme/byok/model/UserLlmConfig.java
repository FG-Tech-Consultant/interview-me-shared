package com.interviewme.byok.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;

import java.time.Instant;

/**
 * Per-user "Bring Your Own Key" LLM provider configuration. Encrypted at
 * rest with AES-256-GCM via {@code byokKeyEnvelopeService} bean (master
 * key from {@code LLM_BYOK_MASTER_KEY_B64}).
 *
 * <p>Tenant-scoped: {@code tenantId} denormalized for fast admin queries
 * and to align with the multi-tenant convention. Cross-tenant reads are
 * blocked by service-layer assertions in addition to JPA filter.
 */
@Entity
@Table(name = "user_llm_config",
       uniqueConstraints = @UniqueConstraint(name = "uq_user_llm_config_user_id", columnNames = "user_id"))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class UserLlmConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    /** One of: openai, claude, gemini, custom-openai. */
    @Column(nullable = false, length = 32)
    private String provider;

    @Column(nullable = false, length = 128)
    private String model;

    /** Only set when provider = custom-openai (e.g. "http://localhost:11434/v1"). */
    @Column(name = "custom_base_url", length = 512)
    private String customBaseUrl;

    /** AES-256-GCM ciphertext (with appended 16-byte tag). */
    @Column(name = "encrypted_api_key", nullable = false)
    private byte[] encryptedApiKey;

    /** 12-byte random IV per row. */
    @Column(name = "iv", nullable = false)
    private byte[] iv;

    /** AAD = ("byok:" + userId).getBytes(UTF-8) — binds row to its owner. */
    @Column(name = "aad")
    private byte[] aad;

    /** OK | FAILED | null (never tested). */
    @Column(name = "last_test_status", length = 8)
    private String lastTestStatus;

    @Column(name = "last_test_at")
    private Instant lastTestAt;

    /** INVALID_API_KEY | PROVIDER_UNREACHABLE | MODEL_NOT_FOUND | RATE_LIMITED. */
    @Column(name = "last_test_error", length = 64)
    private String lastTestError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Override the toString to NEVER expose key material. */
    @Override
    public String toString() {
        return "UserLlmConfig{id=" + id + ", userId=" + userId + ", tenantId=" + tenantId
            + ", provider=" + provider + ", model=" + model + ", hasApiKey=" + (encryptedApiKey != null) + "}";
    }
}
