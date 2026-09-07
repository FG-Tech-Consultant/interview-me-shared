package com.interviewme.controller.admin;

import com.interviewme.aichat.dto.telemetry.ConversationDetail;
import com.interviewme.aichat.dto.telemetry.ConversationRow;
import com.interviewme.aichat.dto.telemetry.TelemetryFilter;
import com.interviewme.aichat.dto.telemetry.TelemetryOverview;
import com.interviewme.aichat.service.LlmTelemetryService;
import com.interviewme.model.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Spec 049 — admin LLM telemetry &amp; cost analytics.
 *
 * <p>Answers the questions the raw {@code llm_usage_event} ledger could not: what a
 * whole conversation (interview) consumes and costs, how many questions it has, what a
 * single question costs, and how all of that splits by request kind, model, provider
 * and time.
 *
 * <p><b>Authorization</b> mirrors {@link UsageAdminController}: an explicit
 * {@code "ADMIN".equals(user.getRole())} test rather than an annotation, so the check
 * is visible at the call site. Tenant scope is the default and is intrinsic to the
 * admin's own {@code tenantId}. Platform scope (all tenants) additionally requires the
 * caller to belong to {@code app.telemetry.platform-tenant-id}; an unauthorised request
 * for it is <b>downgraded, not rejected</b>, and the effective scope is echoed in every
 * response so the UI cannot mislabel what it renders.
 *
 * <p><b>All cost figures are estimates</b> at the configured list prices
 * ({@code interviewme.ai.pricing}) — production runs through a subscription proxy whose
 * real marginal cost is ~0.
 */
@RestController
@RequestMapping("/api/admin/telemetry/llm")
@RequiredArgsConstructor
@Slf4j
public class TelemetryAdminController {

    private final LlmTelemetryService telemetryService;

    /** Full dashboard payload (US-1..US-6). */
    @GetMapping("/overview")
    @Transactional(readOnly = true)
    public ResponseEntity<TelemetryOverview> overview(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String sessionKind) {

        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!isAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        String effectiveScope = telemetryService.resolveScope(scope, user.getTenantId());
        TelemetryFilter filter = telemetryService.buildFilter(
            effectiveScope, user.getTenantId(), days, kind, model, sessionKind);

        return ResponseEntity.ok(telemetryService.overview(
            effectiveScope, filter, telemetryService.canUsePlatformScope(user.getTenantId())));
    }

    /** Paginated conversation rollup (US-4 table). */
    @GetMapping("/conversations")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> conversations(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String sessionKind,
            @RequestParam(defaultValue = "cost_desc") String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {

        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!isAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        String effectiveScope = telemetryService.resolveScope(scope, user.getTenantId());
        TelemetryFilter filter = telemetryService.buildFilter(
            effectiveScope, user.getTenantId(), days, kind, model, sessionKind);

        List<ConversationRow> rows = telemetryService.conversations(filter, sort, page, size);
        return ResponseEntity.ok(Map.of(
            "scope", effectiveScope,
            "page", page,
            "size", size,
            "total", telemetryService.countConversations(filter),
            "content", rows));
    }

    /**
     * Drill-down into one conversation: rollup header plus every LLM call it made,
     * ordered by question then time.
     */
    @GetMapping("/conversations/{sessionId}")
    @Transactional(readOnly = true)
    public ResponseEntity<ConversationDetail> conversation(
            @AuthenticationPrincipal User user,
            @PathVariable Long sessionId,
            @RequestParam(required = false) String scope) {

        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!isAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        // Tenant admins are pinned to their own tenant; only a platform-scope caller
        // may read a conversation belonging to another tenant.
        String effectiveScope = telemetryService.resolveScope(scope, user.getTenantId());
        Long tenantGuard = LlmTelemetryService.SCOPE_PLATFORM.equals(effectiveScope)
            ? null : user.getTenantId();

        ConversationDetail detail = telemetryService.conversationDetail(sessionId, tenantGuard);
        if (detail == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(detail);
    }

    /** CSV export of the conversation rollup for offline auditing (US-7). */
    @GetMapping(value = "/conversations.csv", produces = "text/csv")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> conversationsCsv(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String sessionKind,
            @RequestParam(defaultValue = "5000") int limit) {

        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!isAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        String effectiveScope = telemetryService.resolveScope(scope, user.getTenantId());
        TelemetryFilter filter = telemetryService.buildFilter(
            effectiveScope, user.getTenantId(), days, kind, model, sessionKind);

        byte[] body = telemetryService.conversationsCsv(filter, limit).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"llm-conversations-" + effectiveScope + "-" + days + "d.csv\"")
            .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
            .body(body);
    }

    /**
     * Reprices historical rows written before this feature existed (US-9).
     * Idempotent — a second call finds nothing left to price. Restricted to the
     * platform tenant: it rewrites rows across every tenant.
     */
    @PostMapping("/backfill-costs")
    public ResponseEntity<Map<String, Object>> backfillCosts(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!isAdmin(user) || !telemetryService.canUsePlatformScope(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        LlmTelemetryService.BackfillResult result = telemetryService.backfillCosts();
        log.info("telemetry backfill requested by userId={} result={}", user.getId(), result);
        return ResponseEntity.ok(Map.of(
            "scanned", result.scanned(),
            "priced", result.priced(),
            "stillUnpriced", result.stillUnpriced()));
    }

    private static boolean isAdmin(User user) {
        return "ADMIN".equals(user.getRole());
    }
}
