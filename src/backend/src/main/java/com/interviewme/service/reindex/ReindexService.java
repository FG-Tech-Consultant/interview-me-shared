package com.interviewme.service.reindex;

import com.interviewme.common.util.TenantContext;
import com.interviewme.model.JobPosting;
import com.interviewme.model.Profile;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Admin-triggered, asynchronous reindex of the RAG store. Three scopes:
 * the whole base (purge-then-rebuild every profile + job posting), a single
 * profile, or a single job posting. Each run is tracked by an in-memory
 * {@link ReindexJob} so the admin UI can poll progress.
 *
 * <p>The orchestration loop runs on the virtual-thread {@code taskExecutor};
 * the actual per-entity DB work is delegated to {@link ReindexWorker} (one
 * transaction each) and the embedding/chunk writes drain on the bounded
 * {@code reindexExecutor}. ADMIN-gating happens at the controller.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReindexService {

    /** Keep the last N jobs visible in the admin UI; older ones roll off. */
    private static final int MAX_HISTORY = 50;

    private final ReindexWorker worker;
    private final ProfileRepository profileRepository;
    private final JobPostingRepository jobPostingRepository;

    private final ConcurrentMap<String, ReindexJob> jobs = new ConcurrentHashMap<>();
    private final Deque<String> history = new ArrayDeque<>();

    private synchronized ReindexJob register(ReindexJob.Scope scope, Long targetId, Long userId) {
        ReindexJob job = new ReindexJob(UUID.randomUUID().toString(), scope, targetId, userId, Instant.now());
        jobs.put(job.getId(), job);
        history.addFirst(job.getId());
        while (history.size() > MAX_HISTORY) {
            String evicted = history.removeLast();
            jobs.remove(evicted);
        }
        return job;
    }

    public ReindexJob get(String jobId) {
        return jobs.get(jobId);
    }

    public synchronized List<ReindexJob> recent() {
        List<ReindexJob> out = new ArrayList<>(history.size());
        for (String id : history) {
            ReindexJob j = jobs.get(id);
            if (j != null) out.add(j);
        }
        return out;
    }

    // --- entry points: register synchronously, run asynchronously ---------

    public ReindexJob startAll(Long userId) {
        ReindexJob job = register(ReindexJob.Scope.ALL, null, userId);
        runAll(job);
        return job;
    }

    public ReindexJob startProfile(Long profileId, Long userId) {
        ReindexJob job = register(ReindexJob.Scope.PROFILE, profileId, userId);
        runProfile(job, profileId);
        return job;
    }

    public ReindexJob startJobPosting(Long jobPostingId, Long userId) {
        ReindexJob job = register(ReindexJob.Scope.JOB_POSTING, jobPostingId, userId);
        runJobPosting(job, jobPostingId);
        return job;
    }

    // --- async runners ----------------------------------------------------

    @Async("taskExecutor")
    public void runAll(ReindexJob job) {
        TenantContext.clear();   // cross-tenant: read every tenant's content
        try {
            log.info("Reindex ALL started job={} by user={}", job.getId(), job.getRequestedByUserId());
            worker.purgeAll();

            // findAll() is acceptable here: one-shot admin maintenance, not a
            // hot path. Deleted rows are skipped in the loop.
            List<Profile> profiles = profileRepository.findAll();
            for (Profile profile : profiles) {
                if (profile.getDeletedAt() != null) continue;
                worker.reindexProfile(job, profile.getId());
            }

            List<JobPosting> postings = jobPostingRepository.findByDeletedAtIsNull();
            for (JobPosting posting : postings) {
                worker.reindexJobPosting(job, posting.getId());
            }

            job.completed(Instant.now());
            log.info("Reindex ALL done job={} profiles={} skills={} jobs={} edu={} projects={} stories={} postings={} errors={}",
                job.getId(), job.profiles().get(), job.skills().get(), job.jobs().get(),
                job.education().get(), job.projects().get(), job.stories().get(),
                job.jobPostings().get(), job.errors().get());
        } catch (Exception e) {
            job.failed(Instant.now(), e.getMessage());
            log.error("Reindex ALL failed job={}: {}", job.getId(), e.getMessage(), e);
        }
    }

    @Async("taskExecutor")
    public void runProfile(ReindexJob job, Long profileId) {
        TenantContext.clear();
        try {
            log.info("Reindex PROFILE {} started job={}", profileId, job.getId());
            worker.reindexProfile(job, profileId);
            job.completed(Instant.now());
            log.info("Reindex PROFILE {} done job={} errors={}", profileId, job.getId(), job.errors().get());
        } catch (Exception e) {
            job.failed(Instant.now(), e.getMessage());
            log.error("Reindex PROFILE {} failed job={}: {}", profileId, job.getId(), e.getMessage(), e);
        }
    }

    @Async("taskExecutor")
    public void runJobPosting(ReindexJob job, Long jobPostingId) {
        TenantContext.clear();
        try {
            log.info("Reindex JOB_POSTING {} started job={}", jobPostingId, job.getId());
            worker.reindexJobPosting(job, jobPostingId);
            job.completed(Instant.now());
            log.info("Reindex JOB_POSTING {} done job={} errors={}", jobPostingId, job.getId(), job.errors().get());
        } catch (Exception e) {
            job.failed(Instant.now(), e.getMessage());
            log.error("Reindex JOB_POSTING {} failed job={}: {}", jobPostingId, job.getId(), e.getMessage(), e);
        }
    }
}
