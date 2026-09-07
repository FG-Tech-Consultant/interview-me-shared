package com.interviewme.event;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.model.UserSkill;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Regression guard for the orphaned-chunk bug: deleting/unpublishing a content
 * unit MUST purge its document_chunk rows (not just the content_embedding row),
 * otherwise the chunk — which carries its own vector + BM25 search_vector —
 * keeps surfacing in hybrid retrieval. Also covers the JOB_POSTING separate
 * scope (index while ACTIVE, purge otherwise).
 */
@ExtendWith(MockitoExtension.class)
class ContentChangedEventListenerTest {

    @Mock EmbeddingService embeddingService;
    @Mock ChunkingService chunkingService;

    @InjectMocks ContentChangedEventListener listener;

    @Test
    void unpublishingSkill_purgesEmbeddingAndChunks() {
        UserSkill skill = new UserSkill();
        skill.setId(42L);
        skill.setTenantId(7L);
        skill.setVisibility("private");   // not public → delete branch

        listener.onSkillChanged(skill);

        verify(embeddingService).deleteEmbedding(7L, ContentType.SKILL, 42L);
        verify(chunkingService).deleteChunks(7L, ContentType.SKILL, 42L);   // the fix
    }

    @Test
    void activeJobPosting_isIndexedInSeparateScope() {
        JobPosting job = new JobPosting();
        job.setId(100L);
        job.setTenantId(3L);
        job.setTitle("Staff Engineer");
        job.setStatus(JobPostingStatus.ACTIVE);

        listener.onJobPostingChanged(job);

        verify(embeddingService).generateEmbedding(eq(3L), eq(ContentType.JOB_POSTING), eq(100L), anyString());
        verify(chunkingService).chunkAndStore(eq(3L), eq(ContentType.JOB_POSTING), eq(100L), anyString());
        verify(chunkingService, never()).deleteChunks(anyLong(), any(), anyLong());
    }

    @Test
    void closedJobPosting_isPurgedFromIndex() {
        JobPosting job = new JobPosting();
        job.setId(101L);
        job.setTenantId(3L);
        job.setTitle("Staff Engineer");
        job.setStatus(JobPostingStatus.CLOSED);

        listener.onJobPostingChanged(job);

        verify(embeddingService).deleteEmbedding(3L, ContentType.JOB_POSTING, 101L);
        verify(chunkingService).deleteChunks(3L, ContentType.JOB_POSTING, 101L);
    }
}
