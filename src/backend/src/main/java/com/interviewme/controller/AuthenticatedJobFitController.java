package com.interviewme.controller;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.dto.job.JobFitChatResponse;
import com.interviewme.model.User;
import com.interviewme.service.JobFitFromProfileService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
@Slf4j
public class AuthenticatedJobFitController {

    private final JobFitFromProfileService jobFitFromProfileService;

    /**
     * POST /api/v1/jobs/{slug}/fit-from-profile — authenticated candidate
     * runs an instant fit assessment against the job using their stored
     * profile + skills + experience instead of typing a self-description
     * into the public JobFit chat. Returns the same JobFitChatResponse so
     * the frontend can reuse the FitScore badge component.
     */
    @PostMapping("/{slug}/fit-from-profile")
    @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK, retryAfterSeconds = 10,
        rationale = "same chat path as public visitor, auth side")
    public ResponseEntity<JobFitChatResponse> fitFromProfile(
            Authentication authentication,
            @PathVariable String slug,
            @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
        User user = (User) authentication.getPrincipal();
        log.info("Authenticated fit-from-profile userId={} slug={} acceptLang={}",
            user.getId(), slug, acceptLanguage);
        try {
            // Agent A — Accept-Language is the fallback when the user's
            // profile.locale is blank, so the recommendation respects
            // their UI language even if their profile pre-dates locale.
            return ResponseEntity.ok(jobFitFromProfileService.computeFit(user, slug, acceptLanguage));
        } catch (IllegalStateException e) {
            // Bug-fix 2026-05-09 — return 200 + Source.NO_PROFILE instead of
            // 422 with empty body, so the dialog can render an actionable
            // "complete your profile" view (with a CTA to /profile) rather
            // than a generic "couldn't compute fit" error banner. The empty
            // 422 was the visible symptom Fernando reported.
            log.warn("fit-from-profile no_profile userId={} reason={}", user.getId(), e.getMessage());
            return ResponseEntity.ok(JobFitChatResponse.noProfile(e.getMessage()));
        } catch (EntityNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
