package com.interviewme.service.reindex;

import com.interviewme.event.ContentChangedEventListener;
import com.interviewme.model.Education;
import com.interviewme.model.ExperienceProject;
import com.interviewme.model.JobExperience;
import com.interviewme.model.JobPosting;
import com.interviewme.model.Profile;
import com.interviewme.model.Story;
import com.interviewme.model.UserSkill;
import com.interviewme.repository.EducationRepository;
import com.interviewme.repository.ExperienceProjectRepository;
import com.interviewme.repository.JobExperienceRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.StoryRepository;
import com.interviewme.repository.UserSkillRepository;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Per-entity transactional unit of work for an admin reindex. Each public
 * method runs in its OWN transaction (invoked through the Spring proxy from
 * {@link ReindexService}) so a single profile/posting reindexes atomically and
 * the orchestration loop never holds one giant base-wide transaction. The
 * open transaction also keeps the Hibernate session alive for the lazy
 * associations the format helpers touch (e.g. {@code skill.getSkill()}).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReindexWorker {

    private final ContentChangedEventListener listener;
    private final ProfileRepository profileRepository;
    private final UserSkillRepository userSkillRepository;
    private final JobExperienceRepository jobExperienceRepository;
    private final EducationRepository educationRepository;
    private final ExperienceProjectRepository experienceProjectRepository;
    private final StoryRepository storyRepository;
    private final JobPostingRepository jobPostingRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final ContentEmbeddingRepository contentEmbeddingRepository;

    /**
     * Destructive first half of a full reindex: drop every chunk + embedding
     * across all tenants. The rebuild that follows re-creates only live
     * content, so this is also what purges orphaned rows left by pre-fix
     * deletes (the original bug).
     */
    @Transactional
    public void purgeAll() {
        documentChunkRepository.deleteAllChunks();
        contentEmbeddingRepository.deleteAllEmbeddings();
        log.info("Reindex: purged all document_chunk + content_embedding rows");
    }

    /**
     * Rebuild every indexed content unit for one profile: summary + languages,
     * skills, work experiences, education, projects and stories. The listener
     * delete-then-rebuilds each unit, so calling it on live entities both
     * refreshes current content and removes stale chunks for those ids.
     */
    @Transactional
    public void reindexProfile(ReindexJob job, Long profileId) {
        Profile profile = profileRepository.findByIdAndDeletedAtIsNull(profileId).orElse(null);
        if (profile == null) {
            log.warn("Reindex: profile {} not found / deleted — skipped", profileId);
            return;
        }

        // Profile summary + languages (async, REQUIRES_NEW inside the listener).
        try { listener.onProfileChanged(profile); job.profiles().incrementAndGet(); }
        catch (Exception e) { job.errors().incrementAndGet(); log.warn("profile {} reindex failed: {}", profileId, e.getMessage()); }

        List<UserSkill> skills = userSkillRepository
            .findByProfileIdAndDeletedAtIsNullOrderBySkill_CategoryAscSkill_NameAsc(profileId);
        for (UserSkill skill : skills) {
            try { listener.onSkillChanged(skill); job.skills().incrementAndGet(); }
            catch (Exception e) { job.errors().incrementAndGet(); log.warn("skill {} reindex failed: {}", skill.getId(), e.getMessage()); }
        }

        List<JobExperience> jobs = jobExperienceRepository
            .findByProfileIdAndDeletedAtIsNullOrderByStartDateDesc(profileId);
        for (JobExperience je : jobs) {
            try { listener.onJobChanged(je); job.jobs().incrementAndGet(); }
            catch (Exception e) { job.errors().incrementAndGet(); log.warn("job-exp {} reindex failed: {}", je.getId(), e.getMessage()); }
        }

        List<Education> edus = educationRepository
            .findByProfileIdAndDeletedAtIsNullOrderByEndDateDesc(profileId);
        for (Education edu : edus) {
            try { listener.onEducationChanged(edu); job.education().incrementAndGet(); }
            catch (Exception e) { job.errors().incrementAndGet(); log.warn("education {} reindex failed: {}", edu.getId(), e.getMessage()); }
        }

        // Projects hang off work experiences; stories hang off projects.
        List<Long> jobIds = jobs.stream().map(JobExperience::getId).toList();
        if (!jobIds.isEmpty()) {
            List<ExperienceProject> projects = experienceProjectRepository
                .findByJobExperienceIdInAndDeletedAtIsNull(jobIds);
            for (ExperienceProject project : projects) {
                try { listener.onProjectChanged(project); job.projects().incrementAndGet(); }
                catch (Exception e) { job.errors().incrementAndGet(); log.warn("project {} reindex failed: {}", project.getId(), e.getMessage()); }
            }

            List<Long> projectIds = projects.stream().map(ExperienceProject::getId).toList();
            if (!projectIds.isEmpty()) {
                List<Story> stories = storyRepository
                    .findByExperienceProjectIdInAndDeletedAtIsNull(projectIds);
                for (Story story : stories) {
                    try { listener.onStoryChanged(story); job.stories().incrementAndGet(); }
                    catch (Exception e) { job.errors().incrementAndGet(); log.warn("story {} reindex failed: {}", story.getId(), e.getMessage()); }
                }
            }
        }
    }

    /** Rebuild one job posting's JOB_POSTING-scope index entry. */
    @Transactional
    public void reindexJobPosting(ReindexJob job, Long jobPostingId) {
        JobPosting posting = jobPostingRepository.findById(jobPostingId).orElse(null);
        if (posting == null) {
            log.warn("Reindex: job posting {} not found — skipped", jobPostingId);
            return;
        }
        try { listener.onJobPostingChanged(posting); job.jobPostings().incrementAndGet(); }
        catch (Exception e) { job.errors().incrementAndGet(); log.warn("job-posting {} reindex failed: {}", jobPostingId, e.getMessage()); }
    }
}
