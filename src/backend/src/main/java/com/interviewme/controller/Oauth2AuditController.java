package com.interviewme.controller;

import com.interviewme.audit.Oauth2AuditLogDto;
import com.interviewme.audit.Oauth2AuditLogService;
import com.interviewme.dto.publicapi.PageResponse;
import com.interviewme.security.OAuth2Principal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — read API for {@code oauth2_audit_log}.
 *
 * <p>{@code GET /api/public/v1/audit} — gated by the {@code audit:read}
 * scope (already in the {@code COMPANY_ADMIN_SCOPES} vocabulary in
 * {@code ApiClientService}). Tenant scoping is enforced via the
 * {@code tenant_id} JWT claim — the request's caller-supplied query
 * params CANNOT influence which tenant's rows are returned (multi-
 * tenant defense in depth, hard rule #1: scope check + service-layer
 * tenant gate).
 *
 * <h3>Query parameters</h3>
 * <ul>
 *   <li>{@code from} — ISO-8601, inclusive lower bound on requestAt</li>
 *   <li>{@code to} — ISO-8601, exclusive upper bound on requestAt</li>
 *   <li>{@code path} — exact match on path</li>
 *   <li>{@code page} — 0-indexed, default 0</li>
 *   <li>{@code pageSize} — default 50, max 200</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/public/v1/audit")
@RequiredArgsConstructor
public class Oauth2AuditController {

    private final Oauth2AuditLogService auditLogService;

    /**
     * Tenant-scoped paginated audit query.
     *
     * <p>Note: the controller is annotated {@code @Transactional(readOnly=true)}
     * to give Hibernate the read-only hint, but the service method is
     * also annotated {@code @Transactional(readOnly=true)} so this
     * works whether or not Spring's controller-level tx propagation is
     * effective (hard rule #2: don't double-wrap a controller @Transactional
     * around a service that catches and remaps exceptions to HTTP codes;
     * here the service throws {@link IllegalStateException} only on a
     * caller bug, never to remap).
     */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_audit:read')")
    @Transactional(readOnly = true)
    public ResponseEntity<PageResponse<Oauth2AuditLogDto>> getAuditLog(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) String path,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int pageSize) {

        // Multi-tenant defense in depth: tenant comes from the JWT
        // claim only, never from a query parameter or header.
        OAuth2Principal principal = OAuth2Principal.from(jwt);
        Long tenantId = principal.tenantId();
        if (tenantId == null) {
            // Should never happen — the resource server validates the
            // token before we get here, and ApiClientService refuses
            // to mint tokens without a tenant_id claim. Fail closed.
            throw new AccessDeniedException("Tenant claim missing from access token");
        }

        Page<Oauth2AuditLogDto> result =
            auditLogService.findForTenant(tenantId, from, to, path, page, pageSize);
        return ResponseEntity.ok(PageResponse.from(result));
    }
}
