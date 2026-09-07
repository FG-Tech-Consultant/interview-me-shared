package com.interviewme.controller.admin;

import com.interviewme.security.jwk.JwkRotationScheduler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Admin-only override for emergency rotation. Fires
 * {@link JwkRotationScheduler#rotateNow()} which generates a fresh
 * ACTIVE key and demotes the previous one to PREVIOUS regardless of
 * its age.
 *
 * <p>Path matches the {@code /api/admin/**} matcher in
 * {@code SecurityConfig} which already enforces {@code ROLE_ADMIN}; the
 * extra {@link PreAuthorize} is defense-in-depth.
 */
@RestController
@RequestMapping("/api/admin/oauth2/keys")
@RequiredArgsConstructor
@Slf4j
public class OAuth2KeyAdminController {

    private final JwkRotationScheduler scheduler;

    @PostMapping("/rotate")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<Map<String, Object>> rotate() {
        JwkRotationScheduler.RotationResult result = scheduler.rotateNow();
        Map<String, Object> body = new HashMap<>();
        body.put("newKid", result.newKid());
        body.put("previousKid", result.previousKid());
        body.put("rotatedAt", result.rotatedAt() != null
            ? result.rotatedAt() : OffsetDateTime.now());
        log.info("Manual OAuth2 key rotation triggered — new={} previous={}",
            result.newKid(), result.previousKid());
        return ResponseEntity.ok(body);
    }
}
