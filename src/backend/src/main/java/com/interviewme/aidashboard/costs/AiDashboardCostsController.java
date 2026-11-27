package com.interviewme.aidashboard.costs;

import com.interviewme.model.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spec 057 Lane A — the Costs tab of the admin AI dashboard.
 *
 * <p>{@code /api/admin/**} is already {@code hasRole("ADMIN")} in SecurityConfig; the explicit
 * check below mirrors {@code TelemetryAdminController} so the rule is visible at the call site.
 * Scope is never requested by the client: the platform tenant sees every tenant, any other
 * admin sees its own tenant, and the response echoes which one it got.
 */
@RestController
@RequestMapping("/api/admin/ai-dashboard")
@RequiredArgsConstructor
public class AiDashboardCostsController {

    private final AiDashboardCostsService costsService;

    @GetMapping("/costs")
    @Transactional(readOnly = true)
    public ResponseEntity<CostsDashboardResponse> costs(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "30") int days) {
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        if (!"ADMIN".equals(user.getRole())) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(costsService.costs(user.getTenantId(), days));
    }
}
