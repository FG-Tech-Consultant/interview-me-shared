package com.interviewme.model;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Type;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Wave 33 / Spec 030 — Hiring Manager profile.
 *
 * <p>Admin-curated, tenant-scoped, soft-deletable. Public profile is rendered
 * at <code>/m/{tenant-slug}/{hm-slug}</code>; the {@code tenant-slug} segment
 * resolves to the company's slug today (1:1 tenant→company in v1).
 *
 * <p>Decoupled from {@link User} on purpose: a HM may not be a platform user
 * yet (admin curates on their behalf), and the public-facing presentation
 * fields shouldn't bloat the auth boundary on {@code users}. The optional
 * {@code user_id} FK keeps the door open for the v2 claim flow.
 */
@Entity
@Table(name = "hiring_manager")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class HiringManager {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    /** Nullable — populated only when the HM has claimed their profile (future v2). */
    @Column(name = "user_id")
    private Long userId;

    @Column(nullable = false, length = 150)
    private String name;

    /**
     * Per-tenant unique. Enforced by partial unique index
     * {@code uq_hiring_manager_tenant_slug_active(tenant_id, slug) WHERE deleted_at IS NULL}.
     */
    @Column(nullable = false, length = 100)
    private String slug;

    @Column(name = "photo_url", length = 500)
    private String photoUrl;

    @Column(name = "bio_md", columnDefinition = "TEXT")
    private String bioMd;

    @Column(length = 150)
    private String role;

    @Column(name = "years_in_company")
    private Short yearsInCompany;

    @Type(JsonBinaryType.class)
    @Column(name = "tech_stack", columnDefinition = "jsonb")
    private List<String> techStack;

    /**
     * Allowed keys: {@code linkedin}, {@code github}, {@code twitter},
     * {@code mastodon}, {@code website}. Each value must be an https URL ≤ 500 chars.
     * Server-side validation enforces both via {@code HiringManagerSanitizer}.
     */
    @Type(JsonBinaryType.class)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> links;

    /**
     * Privacy-by-default. Lights up the "Chat with hiring manager" CTA on the
     * public page; the actual messaging plumbing ships in Wave 33 / Spec 033.
     */
    @Column(name = "accepts_direct_messages", nullable = false)
    private Boolean acceptsDirectMessages = Boolean.FALSE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (acceptsDirectMessages == null) {
            acceptsDirectMessages = Boolean.FALSE;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
