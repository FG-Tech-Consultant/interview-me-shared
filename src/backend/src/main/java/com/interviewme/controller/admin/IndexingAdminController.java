package com.interviewme.controller.admin;

import com.interviewme.model.User;
import com.interviewme.service.reindex.ReindexJob;
import com.interviewme.service.reindex.ReindexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * ADMIN-only operational endpoints to (re)build the RAG index. Every reindex
 * runs asynchronously: the POST returns 202 with a job id the UI polls via the
 * GET endpoints. Global (ALL) reindex crosses tenants, so it is gated to the
 * platform-global ADMIN role only — same gate as the rest of {@code /api/admin}.
 */
@RestController
@RequestMapping("/api/admin/indexing")
@RequiredArgsConstructor
@Slf4j
public class IndexingAdminController {

    private final ReindexService reindexService;

    private boolean notAdmin(User user) {
        return user == null || !"ADMIN".equals(user.getRole());
    }

    @PostMapping("/reindex/all")
    public ResponseEntity<?> reindexAll(@AuthenticationPrincipal User user) {
        if (notAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        ReindexJob job = reindexService.startAll(user.getId());
        log.info("Admin {} started full reindex job={}", user.getId(), job.getId());
        return ResponseEntity.accepted().body(job.toView());
    }

    @PostMapping("/reindex/profile/{profileId}")
    public ResponseEntity<?> reindexProfile(@AuthenticationPrincipal User user,
                                            @PathVariable Long profileId) {
        if (notAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        ReindexJob job = reindexService.startProfile(profileId, user.getId());
        log.info("Admin {} started profile {} reindex job={}", user.getId(), profileId, job.getId());
        return ResponseEntity.accepted().body(job.toView());
    }

    @PostMapping("/reindex/job-posting/{jobPostingId}")
    public ResponseEntity<?> reindexJobPosting(@AuthenticationPrincipal User user,
                                               @PathVariable Long jobPostingId) {
        if (notAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        ReindexJob job = reindexService.startJobPosting(jobPostingId, user.getId());
        log.info("Admin {} started job-posting {} reindex job={}", user.getId(), jobPostingId, job.getId());
        return ResponseEntity.accepted().body(job.toView());
    }

    @GetMapping("/reindex/jobs")
    public ResponseEntity<?> listJobs(@AuthenticationPrincipal User user) {
        if (notAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<Map<String, Object>> views = reindexService.recent().stream()
            .map(ReindexJob::toView).toList();
        return ResponseEntity.ok(Map.of("jobs", views));
    }

    @GetMapping("/reindex/jobs/{jobId}")
    public ResponseEntity<?> getJob(@AuthenticationPrincipal User user,
                                    @PathVariable String jobId) {
        if (notAdmin(user)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        ReindexJob job = reindexService.get(jobId);
        if (job == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(job.toView());
    }
}
