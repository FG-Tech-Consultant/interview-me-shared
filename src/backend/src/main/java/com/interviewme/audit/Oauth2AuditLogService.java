package com.interviewme.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — fire-and-forget audit writer + paged
 * tenant-scoped reader.
 *
 * <h2>Write side</h2>
 * <p>{@link #writeAsync(Oauth2AuditLog)} delegates to Spring's default
 * task executor (virtual-thread-per-task — see {@code AsyncConfig});
 * Phase 1 deliberately reuses the existing executor instead of adding
 * a bounded one. A failed audit write must NEVER take down the request
 * thread (hard rule #6 — observe-only / log+swallow).
 *
 * <h2>Read side</h2>
 * <p>{@link #findForTenant(Long, OffsetDateTime, OffsetDateTime, String, int, int)}
 * is the single read entrypoint. Tenant scoping is enforced by the
 * caller passing the tenant claim from the JWT — never trusting any
 * query-string {@code tenantId} (multi-tenant defense in depth, hard
 * rule #1).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class Oauth2AuditLogService {

    /** Hard cap on page size to prevent abusive queries. */
    public static final int MAX_PAGE_SIZE = 200;

    private final Oauth2AuditLogRepository repository;

    /**
     * Async, fire-and-forget audit insert. Failure to persist must NOT
     * propagate up — {@link Oauth2AuditFilter} cannot await this and a
     * failed audit row is preferable to a 5xx on the live request.
     */
    @Async
    @Transactional
    public void writeAsync(Oauth2AuditLog entry) {
        try {
            repository.save(entry);
        } catch (Exception e) {
            // Log + swallow per hard rule #6. WARN (not ERROR) — losing
            // a single audit row is recoverable; the public-API request
            // already succeeded or already returned its real status.
            log.warn("oauth2 audit write failed tenantId={} path={} status={} cause={}",
                entry.getTenantId(), entry.getPath(), entry.getStatus(),
                e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /**
     * Tenant-scoped paginated read. {@code tenantId} comes from the
     * caller's JWT claim — controllers must never accept a tenantId
     * query parameter and must never source it from anywhere other
     * than the bearer token.
     */
    @Transactional(readOnly = true)
    public Page<Oauth2AuditLogDto> findForTenant(
            Long tenantId,
            OffsetDateTime from,
            OffsetDateTime to,
            String path,
            int page,
            int size) {
        if (tenantId == null) {
            throw new IllegalStateException("tenantId is required (must come from JWT claim)");
        }
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        Pageable pageable = PageRequest.of(safePage, safeSize);
        Page<Oauth2AuditLog> rows = repository.findForTenant(tenantId, from, to, path, pageable);
        return rows.map(Oauth2AuditLogDto::from);
    }

    /**
     * Retention purge — hard-delete rows older than {@code cutoff}.
     * Called by {@link Oauth2AuditPurgeScheduler} daily at 04:00 UTC.
     */
    @Transactional
    public int purgeOlderThan(OffsetDateTime cutoff) {
        return repository.deleteOlderThan(cutoff);
    }
}
