package com.interviewme.controller;

import com.interviewme.dto.publiccompany.PublicCompanyResponse;
import com.interviewme.service.PublicCompanyService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/companies")
@RequiredArgsConstructor
@Slf4j
public class PublicCompanyController {

    private final PublicCompanyService publicCompanyService;

    /**
     * GET /api/public/companies/{slug} — public company snapshot + active job
     * postings. No auth required.
     *
     * <p>Transaction lives in the service layer ({@code PublicCompanyService}).
     * Wrapping this method in {@code @Transactional} would mark the tx
     * rollback-only when the inner service throws {@link EntityNotFoundException},
     * causing Spring to throw {@code UnexpectedRollbackException} on commit
     * even after the catch returns 404 — the client would see a 500.
     * Per AGENTS.md "@Transactional boundary" rule.
     */
    @GetMapping("/{slug}")
    public ResponseEntity<PublicCompanyResponse> getBySlug(@PathVariable String slug) {
        try {
            return ResponseEntity.ok(publicCompanyService.getBySlug(slug));
        } catch (EntityNotFoundException e) {
            log.debug("Public company not found: slug={}", slug);
            return ResponseEntity.notFound().build();
        }
    }
}
