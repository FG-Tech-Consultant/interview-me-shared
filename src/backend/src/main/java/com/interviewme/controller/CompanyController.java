package com.interviewme.controller;

import com.interviewme.consent.ConsentAuditService;
import com.interviewme.dto.company.*;
import com.interviewme.model.User;
import com.interviewme.service.CompanyService;
import com.interviewme.service.CompanyService.CompanySlugFrozenException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/company")
@RequiredArgsConstructor
@Slf4j
public class CompanyController {

    private final CompanyService companyService;
    private final ConsentAuditService consentAuditService;

    // Spec 039 — no controller @Transactional here: CompanyService.registerCompany
    // owns the boundary. The consent audit write (REQUIRES_NEW) must run AFTER the
    // user row commits, otherwise its findByEmail can't see the new user.
    @PostMapping("/register")
    public ResponseEntity<CompanyRegistrationResponse> register(
            @Valid @RequestBody CompanyRegistrationRequest request,
            HttpServletRequest httpRequest) {
        CompanyRegistrationResponse response = companyService.registerCompany(request);

        // Spec 039 — proof-of-consent audit row (termsAccepted enforced by @Valid).
        // Best-effort; ConsentAuditService runs REQUIRES_NEW so it commits independently.
        try {
            String locale = request.locale() != null ? request.locale()
                : httpRequest.getHeader("Accept-Language");
            consentAuditService.recordRegistrationConsent(request.email(), resolveClientIp(httpRequest),
                httpRequest.getHeader("User-Agent"), locale,
                Map.of("method", "company_registration"));
        } catch (Exception ex) {
            log.error("Company registration consent audit write failed: {}", ex.getMessage());
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** XFF first hop (nginx in front), fallback remote addr — same pattern as AuthController. */
    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }

    @GetMapping("/profile")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<CompanyProfileDto> getProfile(Authentication authentication) {
        Long tenantId = ((User) authentication.getPrincipal()).getTenantId();
        CompanyProfileDto profile = companyService.getProfile(tenantId);
        return ResponseEntity.ok(profile);
    }

    @PutMapping("/profile")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<?> updateProfile(
            Authentication authentication,
            @Valid @RequestBody CompanyUpdateRequest request) {
        Long tenantId = ((User) authentication.getPrincipal()).getTenantId();
        try {
            CompanyProfileDto profile = companyService.updateProfile(tenantId, request);
            return ResponseEntity.ok(profile);
        } catch (CompanySlugFrozenException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of(
                    "error", "company_slug_frozen",
                    "currentSlug", ex.getCurrentSlug(),
                    "hint", "Slug is frozen because PUBLIC jobs are live. Contact support."
                ));
        }
    }

    @GetMapping("/dashboard")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<CompanyDashboardDto> getDashboard(Authentication authentication) {
        Long tenantId = ((User) authentication.getPrincipal()).getTenantId();
        CompanyDashboardDto dashboard = companyService.getDashboardMetrics(tenantId);
        return ResponseEntity.ok(dashboard);
    }
}
