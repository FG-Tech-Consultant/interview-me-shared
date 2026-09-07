package com.interviewme.controller;

import com.interviewme.dto.skill.SkillDto;
import com.interviewme.service.SkillService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * First-party (session-auth) view over the curated skill taxonomy. Mirrors
 * {@link PublicApiController#getSkillTaxonomy(String)} (ADR-007 EP-5) but lives
 * inside the JWT/cookie auth bucket so the candidate-side UI does not need an
 * OAuth2 client credential to populate Autocomplete pickers.
 *
 * <p>PM feedback 2026-05-06 (item #3): the resume/profile skills tag editor
 * should be backed by the platform-curated skills base, with a "Only my skills"
 * client-side filter toggle. The frontend caches this response in React Query
 * for 5 minutes; the {@code Cache-Control} header reinforces that on the wire.
 */
@RestController
@RequestMapping("/api/v1/skills/taxonomy")
@RequiredArgsConstructor
@Slf4j
public class SkillTaxonomyController {

    private final SkillService skillService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<SkillDto>> getTaxonomy() {
        log.info("GET /api/v1/skills/taxonomy");
        List<SkillDto> taxonomy = skillService.findAllActive();
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePrivate())
            .body(taxonomy);
    }
}
