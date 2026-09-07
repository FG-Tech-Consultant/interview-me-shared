package com.interviewme.byok.controller;

import com.interviewme.byok.dto.MaskedByokConfigResponse;
import com.interviewme.byok.dto.SaveByokRequest;
import com.interviewme.byok.dto.TestConnectionRequest;
import com.interviewme.byok.dto.TestConnectionResponse;
import com.interviewme.byok.service.ByokTestRateLimiter;
import com.interviewme.byok.service.UserLlmConfigService;
import com.interviewme.model.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ai-settings/byok")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("isAuthenticated()")
public class UserLlmConfigController {

    private final UserLlmConfigService service;
    private final ByokTestRateLimiter rateLimiter;

    @GetMapping
    public ResponseEntity<MaskedByokConfigResponse> getMine(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        return service.getMaskedForUser(user.getId(), user.getTenantId())
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping
    public ResponseEntity<MaskedByokConfigResponse> saveOrUpdate(
            Authentication authentication,
            @Valid @RequestBody SaveByokRequest request) {
        User user = (User) authentication.getPrincipal();
        MaskedByokConfigResponse saved = service.saveOrUpdate(user.getId(), user.getTenantId(), request);
        return ResponseEntity.ok(saved);
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        service.delete(user.getId(), user.getTenantId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/test")
    public ResponseEntity<TestConnectionResponse> testConnection(
            Authentication authentication,
            @Valid @RequestBody TestConnectionRequest request) {
        User user = (User) authentication.getPrincipal();
        ByokTestRateLimiter.Decision decision = rateLimiter.check(user.getId());
        if (decision == ByokTestRateLimiter.Decision.HARD_LIMIT
                || decision == ByokTestRateLimiter.Decision.SOFT_LIMIT) {
            log.info("BYOK test-connection rate-limited userId={} decision={}", user.getId(), decision);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(TestConnectionResponse.failure(decision.name()));
        }
        TestConnectionResponse result = service.testConnection(
            request.provider(), request.model(), request.customBaseUrl(), request.apiKey());
        return ResponseEntity.ok(result);
    }
}
