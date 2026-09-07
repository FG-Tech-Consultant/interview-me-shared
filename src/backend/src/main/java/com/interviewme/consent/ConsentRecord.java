package com.interviewme.consent;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Type;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Spec 039 — append-only consent/audit event (LGPD Art. 8 §2 proof-of-consent).
 *
 * <p>Deliberately NOT under the Hibernate {@code tenantFilter}: rows are
 * written in anonymous contexts (public chat) where no authenticated tenant
 * exists, and forget-me must reach rows across contexts. {@code tenantId} is
 * a plain reporting column, not an isolation boundary (same rationale as
 * {@code LlmUsageEvent} / {@code Oauth2AuditLog}).
 *
 * <p>No FK to users/tenant so the legal proof survives account deletion.
 * Forget-me ANONYMIZES subject columns instead of deleting rows — see
 * {@link ConsentRecordRepository#anonymizeByAnonSessionIds} /
 * {@link ConsentRecordRepository#anonymizeByUserId}.
 */
@Entity
@Table(name = "consent_record")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConsentRecord {

    /** Placeholder written over ip/user-agent when a subject exercises forget-me. */
    public static final String ANONYMIZED = "ANONYMIZED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_type", nullable = false, length = 32)
    private ConsentType consentType;

    @Column(name = "terms_version", nullable = false, length = 16)
    private String termsVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Column(name = "locale", length = 10)
    private String locale;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "anon_session_id", length = 64)
    private String anonSessionId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Type(JsonBinaryType.class)
    @Column(name = "metadata", columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }
}
