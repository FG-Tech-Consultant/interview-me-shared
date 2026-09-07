package com.interviewme.controller;

import com.interviewme.dto.hiringmanager.HiringManagerCreateRequest;
import com.interviewme.dto.hiringmanager.HiringManagerResponse;
import com.interviewme.dto.hiringmanager.HiringManagerUpdateRequest;
import com.interviewme.service.HiringManagerSanitizer.BioContainsHtmlException;
import com.interviewme.service.HiringManagerSanitizer.InvalidUrlException;
import com.interviewme.service.HiringManagerService;
import com.interviewme.service.HiringManagerService.SlugAlreadyInUseException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Wave 33 / Spec 030 — Admin CRUD endpoints for HiringManager profiles.
 *
 * <p>Authorization: every endpoint is gated by
 * {@code @PreAuthorize("hasRole('COMPANY_ADMIN')")} (im-implementer hard
 * rule #1, layer 1) AND the service-layer explicit
 * {@code tenantId == currentTenantId} guard (layer 2).
 *
 * <p>Transactional boundary (im-implementer hard rule #2):
 * <ul>
 *   <li>GET endpoints carry {@code @Transactional(readOnly=true)} — they
 *       don't catch any application exceptions that the service throws.</li>
 *   <li>POST/PUT/DELETE endpoints DO NOT carry {@code @Transactional} —
 *       they catch business exceptions ({@link SlugAlreadyInUseException},
 *       {@link BioContainsHtmlException}) and remap to 4xx. Wrapping them
 *       would force {@code UnexpectedRollbackException} when the inner
 *       service marks the tx rollback-only. The transaction lives on the
 *       service methods themselves.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/hiring-managers")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasRole('COMPANY_ADMIN')")
public class HiringManagerController {

    private final HiringManagerService hiringManagerService;

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody HiringManagerCreateRequest request) {
        try {
            HiringManagerResponse response = hiringManagerService.create(request);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (SlugAlreadyInUseException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of(
                    "error", "slug_already_in_use",
                    "slug", ex.getSlug(),
                    "message", "This slug is already in use by another hiring manager. Try a different one."
                ));
        } catch (BioContainsHtmlException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "bio_html_not_allowed", "message", ex.getMessage()));
        } catch (InvalidUrlException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "invalid_url", "message", ex.getMessage()));
        }
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<HiringManagerResponse>> list() {
        return ResponseEntity.ok(hiringManagerService.findAll());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<HiringManagerResponse> getById(@PathVariable Long id) {
        try {
            return ResponseEntity.ok(hiringManagerService.findById(id));
        } catch (EntityNotFoundException ex) {
            // Cross-tenant or missing — same 404 (no leak).
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id,
                                    @Valid @RequestBody HiringManagerUpdateRequest request) {
        try {
            return ResponseEntity.ok(hiringManagerService.update(id, request));
        } catch (EntityNotFoundException ex) {
            return ResponseEntity.notFound().build();
        } catch (SlugAlreadyInUseException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of(
                    "error", "slug_already_in_use",
                    "slug", ex.getSlug(),
                    "message", "This slug is already in use by another hiring manager. Try a different one."
                ));
        } catch (BioContainsHtmlException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "bio_html_not_allowed", "message", ex.getMessage()));
        } catch (InvalidUrlException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "invalid_url", "message", ex.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        try {
            hiringManagerService.delete(id);
            return ResponseEntity.noContent().build();
        } catch (EntityNotFoundException ex) {
            return ResponseEntity.notFound().build();
        }
    }
}
