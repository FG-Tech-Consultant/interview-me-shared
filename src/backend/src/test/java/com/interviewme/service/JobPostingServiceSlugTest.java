package com.interviewme.service;

import com.interviewme.job.url.service.SlugHistoryService;
import com.interviewme.repository.HiringManagerRepository;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Wave 30 — JobPostingService slug helpers.
 *
 * <p>Pure-unit coverage of:
 *   - {@link JobPostingService#isValidSlug(String)} regex contract
 *   - generateSlug() per-company collision suffix
 *   - checkSlugAvailability() suggestion fallback chain
 */
class JobPostingServiceSlugTest {

    private final JobPostingRepository jobRepo = mock(JobPostingRepository.class);
    private final JobApplicationRepository appRepo = mock(JobApplicationRepository.class);
    private final SlugHistoryService slugHistory = mock(SlugHistoryService.class);
    // Spec 030 — HiringManagerRepository is the 4th injected dep on
    // JobPostingService for HM-id resolution; mocked here for the
    // pure-unit slug tests.
    private final HiringManagerRepository hmRepo = mock(HiringManagerRepository.class);

    // Wave 36 — JobMetricsService is wired into JobPostingService for
    // cache invalidation on update / delete. Slug-only unit tests pass
    // null because they exercise no update / delete paths; the service
    // null-checks before invoking metrics invalidation.
    private final JobPostingService service =
        new JobPostingService(jobRepo, appRepo, slugHistory, hmRepo, null, null);

    @Test
    void isValidSlugAcceptsKebabCase() {
        assertThat(JobPostingService.isValidSlug("senior-engineer")).isTrue();
        assertThat(JobPostingService.isValidSlug("jr-2026-0042")).isTrue();
        assertThat(JobPostingService.isValidSlug("a")).isTrue();
        assertThat(JobPostingService.isValidSlug("a1b2")).isTrue();
    }

    @Test
    void isValidSlugRejectsBadPatterns() {
        assertThat(JobPostingService.isValidSlug(null)).isFalse();
        assertThat(JobPostingService.isValidSlug("")).isFalse();
        assertThat(JobPostingService.isValidSlug("-leading")).isFalse();
        assertThat(JobPostingService.isValidSlug("trailing-")).isFalse();
        assertThat(JobPostingService.isValidSlug("UPPER")).isFalse();
        assertThat(JobPostingService.isValidSlug("with space")).isFalse();
        assertThat(JobPostingService.isValidSlug("with_underscore")).isFalse();
        assertThat(JobPostingService.isValidSlug("double--hyphen")).isFalse();
    }

    @Test
    void checkSlugAvailableWhenFree() {
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(42L, "fresh-slug")).thenReturn(false);
        var result = service.checkSlugAvailability("fresh-slug", 42L, null);
        assertThat(result.available()).isTrue();
        assertThat(result.suggested()).isNull();
    }

    @Test
    void checkSlugSuggestsNumericVariantWhenTaken() {
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(42L, "taken")).thenReturn(true);
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(42L, "taken-2")).thenReturn(false);
        var result = service.checkSlugAvailability("taken", 42L, null);
        assertThat(result.available()).isFalse();
        assertThat(result.suggested()).isEqualTo("taken-2");
    }

    @Test
    void checkSlugRejectsInvalidPattern() {
        var result = service.checkSlugAvailability("BAD!", 42L, null);
        assertThat(result.available()).isFalse();
        assertThat(result.suggested()).isNull();
    }

    @Test
    void generateSlugReturnsBaseWhenAvailable() {
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(any(), eq("senior-engineer"))).thenReturn(false);
        String slug = service.generateSlug("Senior Engineer", 42L);
        assertThat(slug).isEqualTo("senior-engineer");
    }

    @Test
    void generateSlugAddsSuffixOnCollision() {
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(any(), eq("senior-engineer")))
            .thenReturn(true);
        when(jobRepo.existsByCompanyIdAndSlugAndDeletedAtIsNull(any(), startsWith("senior-engineer-")))
            .thenReturn(false);
        String slug = service.generateSlug("Senior Engineer", 42L);
        assertThat(slug).startsWith("senior-engineer-");
        assertThat(slug.length()).isGreaterThan("senior-engineer".length());
    }
}
