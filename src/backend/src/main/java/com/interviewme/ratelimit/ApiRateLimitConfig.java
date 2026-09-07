package com.interviewme.ratelimit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — per-tenant override for
 * the IP rate-limit filter. The {@code tokensPerMinute} /
 * {@code tokensPerMinuteAuthed} columns are nullable; null means
 * "fall through to platform default in {@link RateLimitConfigProperties}".
 *
 * <p>Pre-existing rows are NOT seeded — the filter creates a defensive
 * default Bucket from {@link RateLimitConfigProperties} when no row
 * matches. Admins bump a paying customer by upserting a row with a
 * higher cap (e.g. 600 / 6000); v1 has no admin REST for this — direct
 * SQL via DBA is the v1 escape valve, the admin endpoint is documented
 * as a follow-up wave.
 */
@Entity
@Table(name = "api_rate_limit_config")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApiRateLimitConfig {

    @Id
    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "tokens_per_minute")
    private Integer tokensPerMinute;

    @Column(name = "tokens_per_minute_authed")
    private Integer tokensPerMinuteAuthed;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
