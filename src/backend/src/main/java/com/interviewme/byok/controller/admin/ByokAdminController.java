package com.interviewme.byok.controller.admin;

import com.interviewme.byok.model.UserLlmConfig;
import com.interviewme.byok.repository.UserLlmConfigRepository;
import com.interviewme.common.util.TenantContext;
import com.interviewme.model.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Admin-only listing of users with BYOK enabled. Returns metadata only —
 * never decrypts the API key. Used for support diagnostics ("user X says
 * their chat is broken — what provider are they configured against?").
 */
@RestController
@RequestMapping("/api/admin/byok")
@RequiredArgsConstructor
@Slf4j
public class ByokAdminController {

    private final UserLlmConfigRepository repo;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> list(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (user == null || !"ADMIN".equals(user.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        // Admin lists across all tenants — disable tenant filter for the
        // duration of this query (mirrors AdminController.getGlobalStats).
        Long savedTenantId = TenantContext.getTenantId();
        TenantContext.clear();
        try {
            Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
            Page<UserLlmConfig> rows = repo.findAll(pageable);
            List<Map<String, Object>> items = rows.getContent().stream()
                .map(c -> Map.<String, Object>of(
                    "userId", c.getUserId(),
                    "tenantId", c.getTenantId(),
                    "provider", c.getProvider(),
                    "model", c.getModel(),
                    "customBaseUrl", c.getCustomBaseUrl() == null ? "" : c.getCustomBaseUrl(),
                    "hasApiKey", c.getEncryptedApiKey() != null && c.getEncryptedApiKey().length > 0,
                    "lastTestStatus", c.getLastTestStatus() == null ? "" : c.getLastTestStatus(),
                    "updatedAt", c.getUpdatedAt() == null ? "" : c.getUpdatedAt().toString()
                ))
                .toList();
            return ResponseEntity.ok(Map.of(
                "items", items,
                "page", rows.getNumber(),
                "size", rows.getSize(),
                "totalElements", rows.getTotalElements(),
                "totalPages", rows.getTotalPages()
            ));
        } finally {
            TenantContext.setTenantId(savedTenantId);
        }
    }
}
