package com.interviewme.controller;

import com.interviewme.aichat.dto.RagAuditStats;
import com.interviewme.common.util.TenantContext;
import com.interviewme.service.RagAuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Spec 043 — operator-facing aggregate stats over the RAG audit history,
 * grouped by strategy. Authenticated + tenant-scoped (via {@link TenantContext});
 * raw per-row browsing is intentionally not exposed here (Phase 2).
 */
@RestController
@RequestMapping("/api/chat/rag-audit")
@RequiredArgsConstructor
@Slf4j
public class RagAuditController {

    private final RagAuditService ragAuditService;

    /**
     * GET /api/chat/rag-audit/stats?from=&to= — per-strategy aggregates.
     * Defaults to the last 30 days when the window is omitted.
     */
    @GetMapping("/stats")
    @Transactional(readOnly = true)
    public ResponseEntity<RagAuditStats> stats(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        Long tenantId = TenantContext.getTenantId();
        OffsetDateTime toResolved = to != null ? to : OffsetDateTime.now();
        OffsetDateTime fromResolved = from != null ? from : toResolved.minus(30, ChronoUnit.DAYS);
        return ResponseEntity.ok(ragAuditService.getStats(tenantId, fromResolved, toResolved));
    }
}
