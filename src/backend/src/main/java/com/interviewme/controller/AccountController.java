package com.interviewme.controller;

import com.interviewme.common.dto.CompleteProfileRequest;
import com.interviewme.common.dto.UserInfoResponse;
import com.interviewme.model.User;
import com.interviewme.service.AccountDeletionService;
import com.interviewme.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/account")
@RequiredArgsConstructor
@Slf4j
public class AccountController {

    private final AccountDeletionService accountDeletionService;
    private final AuthService authService;

    @DeleteMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> deleteAccount(
            @RequestBody Map<String, String> body,
            Authentication authentication) {

        String confirmation = body.get("confirmation");
        if (!"DELETE MY ACCOUNT".equals(confirmation)) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "CONFIRMATION_REQUIRED",
                "message", "Provide confirmation text 'DELETE MY ACCOUNT' to proceed."
            ));
        }

        User user = (User) authentication.getPrincipal();
        Map<String, Integer> deletedCounts = accountDeletionService.deleteAccount(
            user.getTenantId(), user.getId()
        );

        return ResponseEntity.ok(Map.of(
            "message", "Account and all associated data have been permanently deleted.",
            "deletedCounts", deletedCounts
        ));
    }

    /**
     * 2026-05-06 PM feedback #5 (gap A) — post-signup CPF capture gate.
     *
     * <p>One-shot endpoint: candidates who landed via Google OAuth (or
     * any path that didn't capture a CPF) call this once to back-fill
     * their CPF before the SPA lets them off the gate. Subsequent calls
     * for the same user return 409 {@code errors.cpfAlreadyRegistered}
     * (mapped from {@link IllegalArgumentException} by
     * {@code GlobalExceptionHandler}). CPF rotation is not supported.
     *
     * <p>No {@code @PreAuthorize} needed — {@code SecurityConfig} already
     * gates {@code /api/**} as authenticated; the controller does not
     * accept any tenant/user identifier from the body, it derives the
     * principal from the JWT, so cross-tenant CPF leaks are not possible.
     */
    @PostMapping("/complete-profile")
    public ResponseEntity<UserInfoResponse> completeProfile(
            @Valid @RequestBody CompleteProfileRequest request,
            Authentication authentication) {
        String email = authentication.getName();
        log.info("complete_profile request email_hash={}", Integer.toHexString(email.hashCode()));
        UserInfoResponse updated = authService.completeProfile(email, request);
        return ResponseEntity.ok(updated);
    }
}
