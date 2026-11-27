package com.interviewme.aidashboard.quality;

import com.interviewme.aichat.service.LlmTelemetryService;
import com.interviewme.model.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spec 057 Lane B — the Quality tab of the admin AI dashboard.
 *
 * <p>{@code /api/admin/**} is already {@code hasRole("ADMIN")}; the explicit check mirrors
 * {@code TelemetryAdminController} so the rule is visible at the call site. Scope is not a
 * client parameter: the platform tenant sees every tenant, any other admin its own tenant,
 * and the response echoes which one it got.
 */
@RestController
@RequestMapping("/api/admin/ai-dashboard")
@RequiredArgsConstructor
public class AiDashboardQualityController {

    private final AiDashboardQualityService qualityService;
    private final RagAuditRejudgeService rejudgeService;
    private final LlmTelemetryService telemetryService;

    @GetMapping("/quality")
    @Transactional(readOnly = true)
    public ResponseEntity<QualityDashboardResponse> quality(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days) {
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!"ADMIN".equals(user.getRole())) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(qualityService.quality(user.getTenantId(), days));
    }

    /**
     * Spec 058 — re-judges past turns that were never scored. Async: returns the job status at
     * once; poll GET. Platform admins only: the job spans every tenant and there is one job per
     * instance, so a tenant admin could neither scope nor see it cleanly.
     * Not {@code @Transactional}: the job runs on its own threads, one write per turn.
     */
    @PostMapping("/quality/rejudge")
    public ResponseEntity<RagAuditRejudgeService.Status> startRejudge(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "90") int days,
            @RequestParam(defaultValue = "2000") int limit,
            @RequestParam(defaultValue = "true") boolean visitorsOnly,
            @RequestParam(defaultValue = "1") int concurrency) {
        ResponseEntity<RagAuditRejudgeService.Status> denied = deny(user);
        if (denied != null) return denied;
        return ResponseEntity.accepted().body(
            rejudgeService.start(null, days, limit, visitorsOnly, concurrency));
    }

    @GetMapping("/quality/rejudge")
    public ResponseEntity<RagAuditRejudgeService.Status> rejudgeStatus(@AuthenticationPrincipal User user) {
        ResponseEntity<RagAuditRejudgeService.Status> denied = deny(user);
        return denied != null ? denied : ResponseEntity.ok(rejudgeService.status());
    }

    @DeleteMapping("/quality/rejudge")
    public ResponseEntity<RagAuditRejudgeService.Status> stopRejudge(@AuthenticationPrincipal User user) {
        ResponseEntity<RagAuditRejudgeService.Status> denied = deny(user);
        if (denied != null) return denied;
        rejudgeService.stop();
        return ResponseEntity.ok(rejudgeService.status());
    }

    private <T> ResponseEntity<T> deny(User user) {
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!"ADMIN".equals(user.getRole())
                || !telemetryService.canUsePlatformScope(user.getTenantId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return null;
    }
}
