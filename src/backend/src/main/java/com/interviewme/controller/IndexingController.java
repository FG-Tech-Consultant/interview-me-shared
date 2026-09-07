package com.interviewme.controller;

import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.service.reindex.ReindexJob;
import com.interviewme.service.reindex.ReindexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spec 043 — self-service RAG index rebuild for the authenticated owner's OWN
 * profile (no ADMIN role required, unlike {@code /api/admin/indexing}). Useful
 * to regenerate stale embeddings (e.g. skills embedded before their catalog
 * association was resolved). Strictly scoped to the caller's own profile/job.
 */
@RestController
@RequestMapping("/api/indexing")
@RequiredArgsConstructor
@Slf4j
public class IndexingController {

    private final ReindexService reindexService;
    private final ProfileRepository profileRepository;

    private Long userId(Authentication authentication) {
        return ((User) authentication.getPrincipal()).getId();
    }

    /**
     * POST /api/indexing/reindex/my-profile — rebuild embeddings for the caller's
     * profile. NOT @Transactional: the reindex performs deletes + writes and the
     * worker/listener manage their own (REQUIRES_NEW) transactions. A read-only
     * or wrapping transaction here would abort on the first embedding delete.
     */
    @PostMapping("/reindex/my-profile")
    public ResponseEntity<?> reindexMyProfile(Authentication authentication) {
        Long uid = userId(authentication);
        Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(uid).orElse(null);
        if (profile == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("No profile for the current user");
        }
        ReindexJob job = reindexService.startProfile(profile.getId(), uid);
        log.info("User {} started self-service reindex of own profile {} job={}", uid, profile.getId(), job.getId());
        return ResponseEntity.accepted().body(job.toView());
    }

    /** GET /api/indexing/reindex/jobs/{jobId} — poll a job the caller started. */
    @GetMapping("/reindex/jobs/{jobId}")
    public ResponseEntity<?> getJob(Authentication authentication, @PathVariable String jobId) {
        Long uid = userId(authentication);
        ReindexJob job = reindexService.get(jobId);
        if (job == null || !uid.equals(job.getRequestedByUserId())) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(job.toView());
    }
}
