package com.interviewme.controller.admin;

import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wave 39 — admin-only tenant-wide LLM usage rollup. Per the multi-tenant
 * defense-in-depth rule, the role check is enforced via the explicit
 * {@code "ADMIN".equals(user.getRole())} test here (the tenant scope is
 * intrinsic to the admin's own tenantId — admin reports usage in THEIR
 * tenant only).
 *
 * <p>Returned shape: {@code topUsers, byKind, bySource} — all sorted by
 * tokens DESC. Top-users joins email server-side via UserRepository; we
 * never expose userId-only rows to a client.
 */
@RestController
@RequestMapping("/api/admin/usage")
@RequiredArgsConstructor
@Slf4j
public class UsageAdminController {

    private final UsageQueryService usageQueryService;
    private final UserRepository userRepository;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> getTenantUsage(@AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!"ADMIN".equals(user.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Long tenantId = user.getTenantId();

        List<Map<String, Object>> byKind = usageQueryService.getMonthlyByKindForTenant(tenantId).stream()
            .map(row -> Map.<String, Object>of(
                "kind", row.getRequestKind(),
                "tokens", row.getTotalTokens() == null ? 0L : row.getTotalTokens(),
                "count", row.getEventCount() == null ? 0L : row.getEventCount()
            ))
            .toList();

        List<Map<String, Object>> bySource = usageQueryService.getMonthlyBySourceForTenant(tenantId).stream()
            .map(row -> Map.<String, Object>of(
                "source", row.getSource(),
                "tokens", row.getTotalTokens() == null ? 0L : row.getTotalTokens(),
                "count", row.getEventCount() == null ? 0L : row.getEventCount()
            ))
            .toList();

        List<LlmUsageEventRepository.TopUserRow> rawTop = usageQueryService.getMonthlyTopUsersForTenant(tenantId);
        List<Map<String, Object>> topUsers = rawTop.stream()
            .map(row -> {
                Map<String, Object> m = new HashMap<>();
                m.put("userId", row.getUserId());
                m.put("totalTokens", row.getTotalTokens() == null ? 0L : row.getTotalTokens());
                userRepository.findById(row.getUserId())
                    .filter(u -> tenantId.equals(u.getTenantId())) // tenant defense in depth
                    .ifPresent(u -> m.put("email", u.getEmail()));
                return m;
            })
            .toList();

        Map<String, Object> body = Map.of(
            "topUsers", topUsers,
            "byKind", byKind,
            "bySource", bySource
        );
        return ResponseEntity.ok(body);
    }
}
