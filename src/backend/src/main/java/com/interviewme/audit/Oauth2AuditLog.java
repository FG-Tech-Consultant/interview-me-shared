package com.interviewme.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — public-API request audit row.
 *
 * <p>Written asynchronously by {@link Oauth2AuditFilter} after each
 * request through {@code /api/public/v1/*} completes. Phase 1 ships
 * tracking-only; rate-limiting + per-tenant overrides land in Phase 2.
 *
 * <p>Schema mirrors the Phase-1 column set (intentionally narrower than
 * the full spec 020 §Surface area table — wider columns are additive in
 * Phase 2). {@code tenantId} is NOT NULL because every audited request
 * has been through {@code OAuth2TenantContextFilter} and carries a
 * resolved tenant claim; rows where the tenant is unknown are not
 * audited (see {@link Oauth2AuditFilter}).
 */
@Entity
@Table(name = "oauth2_audit_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Oauth2AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "client_id", length = 120)
    private String clientId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "method", nullable = false, length = 8)
    private String method;

    @Column(name = "path", nullable = false, length = 500)
    private String path;

    @Column(name = "query_string", columnDefinition = "TEXT")
    private String queryString;

    @Column(name = "status", nullable = false)
    private Short status;

    @Column(name = "latency_ms", nullable = false)
    private Integer latencyMs;

    @Column(name = "ip", length = 45)
    private String ip;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "request_at", nullable = false)
    private OffsetDateTime requestAt;
}
