package com.interviewme.salary.controller;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.model.User;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.service.SalarySuggestionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Wave 31 — single endpoint for LLM-backed salary suggestion. Used by the
 * job-creation wizard's step 4 to pre-fill min/max for the recruiter.
 *
 * <p>BYOK-aware: when the caller has a personal LLM key, the call routes
 * through that key (cache bypassed; cost billed to user). Otherwise the
 * platform default proxy is used and the result is cached for 24h
 * (Caffeine, see {@code SalaryCacheConfig}).
 */
@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
@Slf4j
public class SalarySuggestionController {

    private final SalarySuggestionService service;

    @PostMapping("/suggest-salary")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK,
        rationale = "wizard must complete; manual entry valid UX (canonical reference)")
    public ResponseEntity<SalarySuggestion> suggest(
            Authentication authentication,
            @Valid @RequestBody SalarySuggestRequest request) {
        User user = (User) authentication.getPrincipal();
        SalarySuggestion suggestion = service.suggest(user.getTenantId(), user.getId(), request);
        return ResponseEntity.ok(suggestion);
    }
}
