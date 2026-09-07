package com.interviewme.controller;

import com.interviewme.repository.UserRepository;
import com.interviewme.service.AccountDeletionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/internal/test")
@RequiredArgsConstructor
@Slf4j
public class TestCleanupController {

    private final AccountDeletionService accountDeletionService;
    private final UserRepository userRepository;

    @Value("${test.cleanup.api-key:}")
    private String testApiKey;

    @DeleteMapping("/cleanup")
    @Transactional
    public ResponseEntity<Map<String, Object>> cleanupTestAccounts(
            @RequestHeader("X-Test-Api-Key") String apiKey,
            @RequestBody Map<String, String> body) {

        if (testApiKey.isEmpty() || !testApiKey.equals(apiKey)) {
            return ResponseEntity.status(403).body(Map.of(
                "error", "FORBIDDEN",
                "message", "Invalid test API key."
            ));
        }

        String emailPattern = body.get("emailPattern");
        if (emailPattern == null || emailPattern.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "BAD_REQUEST",
                "message", "emailPattern is required."
            ));
        }

        log.info("Cleaning up test accounts matching pattern: {}", emailPattern);
        int deletedCount = accountDeletionService.deleteAccountsByEmailPattern(emailPattern);

        return ResponseEntity.ok(Map.of(
            "deletedAccounts", deletedCount,
            "message", "Test accounts matching pattern have been deleted."
        ));
    }

    /**
     * 2026-05-06 PM feedback #5 (gap A) — test-only backdoor to clear a
     * user's CPF, simulating the Google-OAuth signup state where the
     * user lands without a CPF on file. Same {@code X-Test-Api-Key}
     * gate as the cleanup endpoint; refuses when the key is unset
     * (production guard).
     *
     * <p>LGPD: never log the previous CPF value — only that the field
     * was cleared and which email it applied to.
     */
    @PostMapping("/clear-cpf")
    @Transactional
    public ResponseEntity<Map<String, Object>> clearCpf(
            @RequestHeader("X-Test-Api-Key") String apiKey,
            @RequestBody Map<String, String> body) {

        if (testApiKey.isEmpty() || !testApiKey.equals(apiKey)) {
            return ResponseEntity.status(403).body(Map.of(
                "error", "FORBIDDEN",
                "message", "Invalid test API key."
            ));
        }

        String email = body.get("email");
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "BAD_REQUEST",
                "message", "email is required."
            ));
        }

        return userRepository.findByEmail(email)
                .map(user -> {
                    user.setCpf(null);
                    userRepository.save(user);
                    log.info("test_clear_cpf email={}", email);
                    return ResponseEntity.ok(Map.<String, Object>of("cleared", true));
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                    "error", "NOT_FOUND",
                    "message", "User not found by email."
                )));
    }
}
