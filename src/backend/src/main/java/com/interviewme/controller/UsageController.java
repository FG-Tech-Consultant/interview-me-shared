package com.interviewme.controller;

import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.byok.service.UserLlmConfigService;
import com.interviewme.model.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Wave 39 — per-user monthly LLM usage rollup. Returns the requester's own
 * data only; cross-user queries belong on the admin endpoint.
 *
 * <p>Authenticated users see {@code monthly.used} (total tokens consumed in
 * the current calendar month, UTC), {@code monthly.cap} (BYOK monthly cap
 * from config), and a per-{@code requestKind} breakdown sorted by tokens
 * descending.
 */
@RestController
@RequestMapping("/api/me/usage")
@RequiredArgsConstructor
@Slf4j
public class UsageController {

    private final UsageQueryService usageQueryService;
    private final UserLlmConfigService userLlmConfigService;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> getMyUsage(@AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        Long userId = user.getId();
        Long tenantId = user.getTenantId();

        long byokUsed = usageQueryService.getMonthlyTokensForUser(userId);
        long platformUsed = usageQueryService.getMonthlyPlatformTokensForUser(userId);
        long cap = usageQueryService.getMonthlyCap();

        boolean byokActive = userLlmConfigService.resolveForCall(userId, tenantId).isPresent();
        // Source label tells the UI which budget is being burned.
        String sourceLabel = byokActive ? "BYOK_USER" : "PLATFORM_PROXY";
        long usedForCap = byokActive ? byokUsed : platformUsed;

        List<Map<String, Object>> byKind = usageQueryService.getMonthlyByKindForUser(userId).stream()
            .map(row -> Map.<String, Object>of(
                "kind", row.getRequestKind(),
                "tokens", row.getTotalTokens() == null ? 0L : row.getTotalTokens(),
                "count", row.getEventCount() == null ? 0L : row.getEventCount()
            ))
            .toList();

        Map<String, Object> body = Map.of(
            "monthly", Map.of(
                "used", usedForCap,
                "cap", cap,
                "source", sourceLabel,
                "byokUsed", byokUsed,
                "platformUsed", platformUsed
            ),
            "byKind", byKind
        );
        return ResponseEntity.ok(body);
    }
}
