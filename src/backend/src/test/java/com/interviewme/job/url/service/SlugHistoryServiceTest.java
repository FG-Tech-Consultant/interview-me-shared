package com.interviewme.job.url.service;

import com.interviewme.job.url.model.SlugHistory;
import com.interviewme.job.url.repository.SlugHistoryRepository;
import com.interviewme.model.JobPosting;
import com.interviewme.repository.JobPostingRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SlugHistoryServiceTest {

    private final SlugHistoryRepository repo = mock(SlugHistoryRepository.class);
    private final JobPostingRepository jobRepo = mock(JobPostingRepository.class);
    private final SlugHistoryService service = new SlugHistoryService(repo, jobRepo);

    @Test
    void recordSlugChangeStoresOldSlugWithDefaultTtl() {
        when(repo.save(any(SlugHistory.class))).thenAnswer(inv -> inv.getArgument(0));
        SlugHistory result = service.recordSlugChange(99L, "old-slug");
        ArgumentCaptor<SlugHistory> captor = ArgumentCaptor.forClass(SlugHistory.class);
        verify(repo).save(captor.capture());
        assertThat(captor.getValue().getJobPostingId()).isEqualTo(99L);
        assertThat(captor.getValue().getOldSlug()).isEqualTo("old-slug");
        assertThat(captor.getValue().getRedirectedUntil())
            .isAfter(OffsetDateTime.now().plusDays(SlugHistoryService.DEFAULT_TTL_DAYS - 1));
        assertThat(result).isSameAs(captor.getValue());
    }

    @Test
    void findActiveAliasReturnsEmptyWhenJobDeleted() {
        SlugHistory history = new SlugHistory();
        history.setJobPostingId(7L);
        when(repo.findActiveAlias(eq("old"), any())).thenReturn(Optional.of(history));
        JobPosting deleted = new JobPosting();
        deleted.setDeletedAt(OffsetDateTime.now());
        when(jobRepo.findById(7L)).thenReturn(Optional.of(deleted));
        assertThat(service.findActiveAlias("old")).isEmpty();
    }

    @Test
    void findActiveAliasReturnsLiveJob() {
        SlugHistory history = new SlugHistory();
        history.setJobPostingId(7L);
        when(repo.findActiveAlias(eq("old"), any())).thenReturn(Optional.of(history));
        JobPosting live = new JobPosting();
        live.setId(7L);
        when(jobRepo.findById(7L)).thenReturn(Optional.of(live));
        assertThat(service.findActiveAlias("old")).contains(live);
    }

    @Test
    void purgeExpiredCallsRepository() {
        when(repo.deleteExpired(any())).thenReturn(3);
        service.purgeExpired();
        verify(repo).deleteExpired(any());
    }
}
