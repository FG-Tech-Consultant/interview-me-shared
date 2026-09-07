package com.interviewme.audit;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — read-side projection of
 * {@link Oauth2AuditLog} for the {@code GET /api/public/v1/audit}
 * endpoint. Mirrors entity columns; redacted query string passes
 * through unchanged (already redacted on write by
 * {@link QueryStringRedactor}).
 */
public record Oauth2AuditLogDto(
    Long id,
    Long tenantId,
    String clientId,
    Long userId,
    String method,
    String path,
    String queryString,
    int status,
    int latencyMs,
    String ip,
    String userAgent,
    OffsetDateTime requestAt
) {
    public static Oauth2AuditLogDto from(Oauth2AuditLog row) {
        return new Oauth2AuditLogDto(
            row.getId(),
            row.getTenantId(),
            row.getClientId(),
            row.getUserId(),
            row.getMethod(),
            row.getPath(),
            row.getQueryString(),
            row.getStatus() == null ? 0 : row.getStatus().intValue(),
            row.getLatencyMs() == null ? 0 : row.getLatencyMs(),
            row.getIp(),
            row.getUserAgent(),
            row.getRequestAt()
        );
    }
}
