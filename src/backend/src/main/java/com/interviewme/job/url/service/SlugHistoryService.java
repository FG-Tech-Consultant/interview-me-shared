package com.interviewme.job.url.service;

import com.interviewme.job.url.model.SlugHistory;
import com.interviewme.job.url.repository.SlugHistoryRepository;
import com.interviewme.model.JobPosting;
import com.interviewme.repository.JobPostingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Wave 30 — slug rename history + alias TTL purge.
 *
 * <p>Rename creates a row with redirected_until = NOW + ttl (default 30d).
 * Public URL hits to the old slug look up here first; if found and
 * still active, return a 301 to the canonical URL. Daily 04:00 UTC
 * purge clears expired rows so the table doesn't grow unbounded.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SlugHistoryService {

    public static final int DEFAULT_TTL_DAYS = 30;

    private final SlugHistoryRepository repository;
    private final JobPostingRepository jobPostingRepository;

    @Transactional
    public SlugHistory recordSlugChange(Long jobPostingId, String oldSlug, int ttlDays) {
        SlugHistory entry = new SlugHistory();
        entry.setJobPostingId(jobPostingId);
        entry.setOldSlug(oldSlug);
        entry.setRedirectedUntil(OffsetDateTime.now().plusDays(ttlDays));
        return repository.save(entry);
    }

    @Transactional
    public SlugHistory recordSlugChange(Long jobPostingId, String oldSlug) {
        return recordSlugChange(jobPostingId, oldSlug, DEFAULT_TTL_DAYS);
    }

    /**
     * Look up an active alias and resolve to the underlying JobPosting.
     * Returns empty if alias TTL expired or job was deleted.
     */
    @Transactional(readOnly = true)
    public Optional<JobPosting> findActiveAlias(String oldSlug) {
        return repository.findActiveAlias(oldSlug, OffsetDateTime.now())
            .flatMap(h -> jobPostingRepository.findById(h.getJobPostingId()))
            .filter(j -> j.getDeletedAt() == null);
    }

    /** Daily 04:00 UTC sweep of expired aliases. */
    @Scheduled(cron = "0 0 4 * * *", zone = "UTC")
    @Transactional
    public void purgeExpired() {
        int deleted = repository.deleteExpired(OffsetDateTime.now());
        if (deleted > 0) {
            log.info("slug_history_purge deleted={}", deleted);
        }
    }
}
