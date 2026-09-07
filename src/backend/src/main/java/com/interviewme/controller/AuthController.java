package com.interviewme.controller;

import com.interviewme.common.dto.AuthResponse;
import com.interviewme.common.dto.ClaimRequest;
import com.interviewme.common.dto.LoginRequest;
import com.interviewme.common.dto.RegisterRequest;
import com.interviewme.common.dto.UserInfoResponse;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.exception.CaptchaInvalidException;
import com.interviewme.service.AuthService;
import com.interviewme.service.captcha.TurnstileVerifier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final AuthService authService;
    private final TurnstileVerifier turnstileVerifier;
    private final ConsentAuditService consentAuditService;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
                                                 HttpServletRequest httpRequest) {
        log.info("Registration request for email: {}", request.email());

        // PM feedback 2026-05-06 #6 — Turnstile gate before user creation.
        // Verifier short-circuits to true when captcha is disabled (dev/test).
        String remoteIp = resolveClientIp(httpRequest);
        if (!turnstileVerifier.verify(request.turnstileToken(), remoteIp)) {
            throw new CaptchaInvalidException("Captcha verification failed");
        }

        AuthResponse response = authService.register(request);

        // Spec 039 — proof-of-consent audit row (termsAccepted was enforced by
        // @Valid above). Best-effort: a consent-write failure must not undo a
        // registration that already committed.
        try {
            String locale = request.locale() != null ? request.locale()
                : httpRequest.getHeader("Accept-Language");
            consentAuditService.recordRegistrationConsent(request.email(), remoteIp,
                httpRequest.getHeader("User-Agent"), locale, null);
        } catch (Exception ex) {
            log.error("Registration consent audit write failed: {}", ex.getMessage());
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * Spec 041 — claim a partner-provisioned account (set password + accept
     * terms). Public: the one-time claim token is the credential. Records a
     * REGISTRATION consent row (best-effort, like {@link #register}).
     */
    @PostMapping("/claim")
    public ResponseEntity<AuthResponse> claim(@Valid @RequestBody ClaimRequest request,
                                              HttpServletRequest httpRequest) {
        AuthResponse response = authService.claim(request);
        try {
            String locale = request.locale() != null ? request.locale()
                : httpRequest.getHeader("Accept-Language");
            consentAuditService.recordRegistrationConsent(response.email(), resolveClientIp(httpRequest),
                httpRequest.getHeader("User-Agent"), locale, java.util.Map.of("method", "account_claim"));
        } catch (Exception ex) {
            log.error("Claim consent audit write failed: {}", ex.getMessage());
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        log.info("Login request for email: {}", request.email());
        AuthResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/me")
    public ResponseEntity<UserInfoResponse> getCurrentUser(Authentication authentication) {
        log.info("Get current user request");
        String email = authentication.getName();
        UserInfoResponse response = authService.getCurrentUser(email);
        return ResponseEntity.ok(response);
    }

    /**
     * Best-effort client IP. Honors X-Forwarded-For (we sit behind nginx) and
     * falls back to the direct remote addr. Returned as a hint for Turnstile;
     * not authoritative.
     */
    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
