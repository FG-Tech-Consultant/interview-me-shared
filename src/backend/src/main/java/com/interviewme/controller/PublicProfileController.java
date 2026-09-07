package com.interviewme.controller;

import com.interviewme.dto.publicprofile.PublicProfileResponse;
import com.interviewme.service.PublicProfileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/public/profiles")
@RequiredArgsConstructor
@Slf4j
public class PublicProfileController {

    private final PublicProfileService publicProfileService;

    /**
     * GET /api/public/profiles/{slug} — public read-only profile snapshot.
     *
     * <p>No controller-level @Transactional — the service owns the boundary.
     * See AGENTS.md "@Transactional boundary" for the rollback-only pitfall.
     */
    @GetMapping("/{slug}")
    public ResponseEntity<PublicProfileResponse> getPublicProfile(@PathVariable String slug) {
        log.info("GET /api/public/profiles/{}", slug);
        PublicProfileResponse response = publicProfileService.getPublicProfile(slug);
        return ResponseEntity.ok(response);
    }
}
