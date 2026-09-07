package com.interviewme.controller.admin;

import com.interviewme.common.util.TenantContext;
import com.interviewme.eval.RagEvalReport;
import com.interviewme.eval.RagEvalRunner;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spec 050 — on-demand golden-dataset evaluation.
 *
 * <p>Admin-only and deliberately not scheduled: a run drives the full chat pipeline once
 * per case and grades each with multiple judge calls, so it costs real tokens. Firing it
 * on a timer would spend continuously to answer a question nobody asked.
 *
 * <p>Not wired into CI — that was descoped. The response carries a baseline verdict, so
 * turning this into a gate later means calling it and failing on
 * {@code baseline.passed == false}, not rebuilding anything.
 *
 * <p>Runs against the tenant's own profile through {@link TenantContext}; it exercises
 * production code paths and writes real chat rows, so point it at a profile you are
 * willing to see chat history on.
 */
@RestController
@RequestMapping("/api/admin/rag-eval")
@RequiredArgsConstructor
@Slf4j
public class RagEvalController {

    private final RagEvalRunner runner;

    /** Request body: which profile to interrogate, plus optional dataset + thresholds. */
    public record RunRequest(
        @NotBlank String profileSlug,
        /** Absolute path to a dataset with real ground truth; blank uses the bundled one. */
        String datasetPath,
        RagEvalRunner.Thresholds thresholds
    ) {}

    /**
     * POST /api/admin/rag-eval/run — runs the dataset and returns the full report.
     *
     * <p>Synchronous on purpose: the caller wants the numbers, and a dataset of this
     * size finishes in the time a human waits. If datasets grow past that, make it a
     * job with a report id rather than silently truncating the run.
     */
    @PostMapping("/run")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RagEvalReport> run(@RequestBody RunRequest request) {
        Long tenantId = TenantContext.getTenantId();
        log.info("rag eval requested tenantId={} slug={} dataset={}",
            tenantId, request.profileSlug(),
            request.datasetPath() == null || request.datasetPath().isBlank() ? "bundled" : request.datasetPath());
        RagEvalReport report = runner.run(
            tenantId, request.profileSlug(), request.datasetPath(), request.thresholds());
        return ResponseEntity.ok(report);
    }
}
