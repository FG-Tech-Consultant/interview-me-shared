package com.interviewme.controller;

import com.interviewme.dto.hiringmanager.PublicHiringManagerResponse;
import com.interviewme.service.PublicHiringManagerService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Wave 33 / Spec 030 — Public hiring-manager profile endpoint.
 *
 * <p>No auth — sits on the {@code /api/public/**} permitAll chain in
 * {@code SecurityConfig}. The transaction lives in the service layer
 * ({@code PublicHiringManagerService}); wrapping this controller in
 * {@code @Transactional} would mark the tx rollback-only when the inner
 * service throws {@link EntityNotFoundException}, causing
 * {@code UnexpectedRollbackException} on commit and a 500 response —
 * per im-implementer hard rule #2 (transaction boundary).
 *
 * <p>404 (not 403) on cross-tenant or missing slug — privacy guard,
 * spec ERROR-5.
 */
@RestController
@RequestMapping("/api/public/companies")
@RequiredArgsConstructor
@Slf4j
public class PublicHiringManagerController {

    private final PublicHiringManagerService publicHiringManagerService;

    @GetMapping("/{companySlug}/hiring-managers/{hmSlug}")
    public ResponseEntity<PublicHiringManagerResponse> getBySlugs(
            @PathVariable String companySlug,
            @PathVariable String hmSlug) {
        try {
            return ResponseEntity.ok(
                publicHiringManagerService.getBySlugs(companySlug, hmSlug));
        } catch (EntityNotFoundException ex) {
            log.debug("Public HM not found: companySlug={} hmSlug={}", companySlug, hmSlug);
            return ResponseEntity.notFound().build();
        }
    }
}
