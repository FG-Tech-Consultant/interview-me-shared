package com.interviewme.controller;

import com.interviewme.dto.recruiter.RecruiterContactRequest;
import com.interviewme.dto.recruiter.RecruiterContactResponse;
import com.interviewme.model.User;
import com.interviewme.service.RecruiterContactService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/recruiter")
@RequiredArgsConstructor
@Slf4j
public class RecruiterContactController {

    private final RecruiterContactService recruiterContactService;

    /**
     * POST /api/v1/recruiter/contact/{slug} — company reaches out to a public-
     * profile candidate. Slug presence on the candidate profile is the consent
     * gate (LGPD): only candidates who published their profile receive contacts.
     */
    @PostMapping("/contact/{slug}")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<RecruiterContactResponse> contactCandidate(
            Authentication authentication,
            @PathVariable String slug,
            @Valid @RequestBody RecruiterContactRequest request) {
        User recruiter = (User) authentication.getPrincipal();
        log.info("Recruiter contact attempt recruiterId={} slug={} type={}",
            recruiter.getId(), slug, request.contactType());

        try {
            RecruiterContactResponse response =
                recruiterContactService.contactCandidate(recruiter, slug, request);
            return ResponseEntity.ok(response);
        } catch (EntityNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                new RecruiterContactResponse(false, null, false, e.getMessage()));
        }
    }
}
