package com.interviewme.aidashboard.security;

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
 * Spec 057 Lane C — Security tab of the admin AI dashboard.
 *
 * <p>Authorization mirrors {@code TelemetryAdminController}: explicit ADMIN check at the call site
 * (on top of {@code /api/admin/**} being {@code hasRole("ADMIN")}). Scope is decided by the
 * service and echoed in the payload.
 */
@RestController
@RequestMapping("/api/admin/ai-dashboard")
@RequiredArgsConstructor
public class AiDashboardSecurityController {

    private final AiDashboardSecurityService service;
    private final JevReplayService jevReplayService;
    private final LlmTelemetryService telemetryService;

    @GetMapping("/security")
    @Transactional(readOnly = true)
    public ResponseEntity<SecurityDashboardResponse> security(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days) {

        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!"ADMIN".equals(user.getRole())) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();

        return ResponseEntity.ok(service.build(user.getTenantId(), days));
    }

    /**
     * Spec 060 — replays past turns through the Jev guard (offline A/B). Async: returns the job status
     * at once; poll GET. Platform admins only (the job spans every tenant, one job per instance).
     * 409 when Jev has no key. Not {@code @Transactional}: one write per turn on the job's own threads.
     */
    @PostMapping("/security/jev-replay")
    public ResponseEntity<JevReplayService.Status> startJevReplay(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "365") int days,
            @RequestParam(defaultValue = "5000") int limit,
            @RequestParam(defaultValue = "false") boolean redo,
            @RequestParam(defaultValue = "2") int concurrency) {
        ResponseEntity<JevReplayService.Status> denied = deny(user);
        if (denied != null) return denied;
        JevReplayService.Status s = jevReplayService.start(days, limit, redo, concurrency);
        return s.configured() ? ResponseEntity.accepted().body(s) : ResponseEntity.status(HttpStatus.CONFLICT).body(s);
    }

    @GetMapping("/security/jev-replay")
    public ResponseEntity<JevReplayService.Status> jevReplayStatus(@AuthenticationPrincipal User user) {
        ResponseEntity<JevReplayService.Status> denied = deny(user);
        return denied != null ? denied : ResponseEntity.ok(jevReplayService.status());
    }

    @DeleteMapping("/security/jev-replay")
    public ResponseEntity<JevReplayService.Status> stopJevReplay(@AuthenticationPrincipal User user) {
        ResponseEntity<JevReplayService.Status> denied = deny(user);
        if (denied != null) return denied;
        jevReplayService.stop();
        return ResponseEntity.ok(jevReplayService.status());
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
