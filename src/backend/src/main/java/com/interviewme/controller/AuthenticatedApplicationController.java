package com.interviewme.controller;

import com.interviewme.dto.job.JobApplicationResponse;
import com.interviewme.model.User;
import com.interviewme.service.AuthenticatedApplicationService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
@Slf4j
public class AuthenticatedApplicationController {

    private final AuthenticatedApplicationService authenticatedApplicationService;

    /**
     * POST /api/v1/jobs/{slug}/apply — authenticated user submits a direct
     * application to an active job posting. Idempotent: re-calling with the
     * same user/job returns the existing application with alreadyExisted=true.
     *
     * <p>Used by the ?applyTo=:slug query-param flow so candidates who clicked
     * Apply on a public job page complete the application automatically after
     * sign-in/sign-up.
     */
    @PostMapping("/{slug}/apply")
    @Transactional
    public ResponseEntity<JobApplicationResponse> applyToJob(
            Authentication authentication,
            @PathVariable String slug) {
        User user = (User) authentication.getPrincipal();
        log.info("Authenticated apply attempt userId={} slug={}", user.getId(), slug);
        try {
            JobApplicationResponse response =
                authenticatedApplicationService.applyToJob(user, slug);
            HttpStatus status = response.alreadyExisted() ? HttpStatus.OK : HttpStatus.CREATED;
            return ResponseEntity.status(status).body(response);
        } catch (EntityNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
    }
}
