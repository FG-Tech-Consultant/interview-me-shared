package com.interviewme.event;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.model.Education;
import com.interviewme.model.ExperienceProject;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.model.Profile;
import com.interviewme.model.Story;
import com.interviewme.model.JobExperience;
import com.interviewme.model.UserSkill;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class ContentChangedEventListener {

    private final EmbeddingService embeddingService;
    private final ChunkingService chunkingService;

    public void onSkillChanged(UserSkill skill) {
        if ("public".equals(skill.getVisibility()) && skill.getDeletedAt() == null) {
            // Spec 043 — never embed a skill whose catalog association isn't loaded:
            // it would serialize as "Skill: Unknown - Category: General ..." and
            // pollute retrieval with near-identical generic rows. Skip + drop stale.
            if (skill.getSkill() == null || skill.getSkill().getName() == null || skill.getSkill().getName().isBlank()) {
                log.warn("Skipping SKILL embedding for userSkill={} — catalog skill not resolved (would embed 'Unknown')",
                        skill.getId());
                embeddingService.deleteEmbedding(skill.getTenantId(), ContentType.SKILL, skill.getId());
                chunkingService.deleteChunks(skill.getTenantId(), ContentType.SKILL, skill.getId());
                return;
            }
            String text = formatSkillText(skill);
            embeddingService.generateEmbedding(skill.getTenantId(), ContentType.SKILL, skill.getId(), text);
            chunkingService.chunkAndStore(skill.getTenantId(), ContentType.SKILL, skill.getId(), text);
        } else {
            embeddingService.deleteEmbedding(skill.getTenantId(), ContentType.SKILL, skill.getId());
            chunkingService.deleteChunks(skill.getTenantId(), ContentType.SKILL, skill.getId());
        }
    }

    public void onStoryChanged(Story story) {
        if ("public".equals(story.getVisibility()) && story.getDeletedAt() == null) {
            String text = formatStoryText(story);
            embeddingService.generateEmbedding(story.getTenantId(), ContentType.STORY, story.getId(), text);
            chunkingService.chunkAndStore(story.getTenantId(), ContentType.STORY, story.getId(), text);
        } else {
            embeddingService.deleteEmbedding(story.getTenantId(), ContentType.STORY, story.getId());
            chunkingService.deleteChunks(story.getTenantId(), ContentType.STORY, story.getId());
        }
    }

    public void onProjectChanged(ExperienceProject project) {
        if ("public".equals(project.getVisibility()) && project.getDeletedAt() == null) {
            String text = formatProjectText(project);
            embeddingService.generateEmbedding(project.getTenantId(), ContentType.PROJECT, project.getId(), text);
            chunkingService.chunkAndStore(project.getTenantId(), ContentType.PROJECT, project.getId(), text);
        } else {
            embeddingService.deleteEmbedding(project.getTenantId(), ContentType.PROJECT, project.getId());
            chunkingService.deleteChunks(project.getTenantId(), ContentType.PROJECT, project.getId());
        }
    }

    public void onJobChanged(JobExperience job) {
        if ("public".equals(job.getVisibility()) && job.getDeletedAt() == null) {
            String text = formatJobText(job);
            embeddingService.generateEmbedding(job.getTenantId(), ContentType.JOB, job.getId(), text);
            chunkingService.chunkAndStore(job.getTenantId(), ContentType.JOB, job.getId(), text);
        } else {
            embeddingService.deleteEmbedding(job.getTenantId(), ContentType.JOB, job.getId());
            chunkingService.deleteChunks(job.getTenantId(), ContentType.JOB, job.getId());
        }
    }

    public void onEducationChanged(Education education) {
        if ("public".equals(education.getVisibility()) && education.getDeletedAt() == null) {
            String text = formatEducationText(education);
            embeddingService.generateEmbedding(education.getTenantId(), ContentType.EDUCATION, education.getId(), text);
            chunkingService.chunkAndStore(education.getTenantId(), ContentType.EDUCATION, education.getId(), text);
        } else {
            embeddingService.deleteEmbedding(education.getTenantId(), ContentType.EDUCATION, education.getId());
            chunkingService.deleteChunks(education.getTenantId(), ContentType.EDUCATION, education.getId());
        }
    }

    /**
     * Job postings (vagas) are indexed in a SEPARATE scope (ContentType.JOB_POSTING)
     * that is excluded from candidate-chat retrieval. A posting is indexed only
     * while it is live (not soft-deleted) AND ACTIVE; pausing, closing or deleting
     * it purges both its embedding and its chunks. Reserved for future
     * company↔candidate matching. (v1.63.0)
     */
    public void onJobPostingChanged(JobPosting job) {
        boolean indexable = job.getDeletedAt() == null && job.getStatus() == JobPostingStatus.ACTIVE;
        if (indexable) {
            String text = formatJobPostingText(job);
            embeddingService.generateEmbedding(job.getTenantId(), ContentType.JOB_POSTING, job.getId(), text);
            chunkingService.chunkAndStore(job.getTenantId(), ContentType.JOB_POSTING, job.getId(), text);
        } else {
            embeddingService.deleteEmbedding(job.getTenantId(), ContentType.JOB_POSTING, job.getId());
            chunkingService.deleteChunks(job.getTenantId(), ContentType.JOB_POSTING, job.getId());
        }
    }

    /**
     * Runs in its OWN transaction (REQUIRES_NEW) so a failure in the
     * best-effort embedding/chunk reindex cannot mark the caller's
     * profile-save transaction rollback-only. Without this, a
     * StaleObjectStateException inside chunkAndStore poisoned the outer
     * transaction even though triggerEmbeddingUpdate swallowed it, throwing
     * UnexpectedRollbackException at commit -> HTTP 500. Safe re lazy-init:
     * only scalar fields and the jsonb `languages` column are read here.
     * (Incident 2026-06-25.)
     */
    @Async("reindexExecutor")
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onProfileChanged(Profile profile) {
        if (profile.getDeletedAt() == null && profile.getSummary() != null && !profile.getSummary().isBlank()) {
            String text = formatProfileSummaryText(profile);
            embeddingService.generateEmbedding(profile.getTenantId(), ContentType.PROFILE_SUMMARY, profile.getId(), text);
            chunkingService.chunkAndStore(profile.getTenantId(), ContentType.PROFILE_SUMMARY, profile.getId(), text);
        } else {
            embeddingService.deleteEmbedding(profile.getTenantId(), ContentType.PROFILE_SUMMARY, profile.getId());
            chunkingService.deleteChunks(profile.getTenantId(), ContentType.PROFILE_SUMMARY, profile.getId());
        }

        // Generate separate LANGUAGE embedding
        if (profile.getDeletedAt() == null && profile.getLanguages() != null && !profile.getLanguages().isEmpty()) {
            String text = formatLanguageText(profile);
            embeddingService.generateEmbedding(profile.getTenantId(), ContentType.LANGUAGE, profile.getId(), text);
            chunkingService.chunkAndStore(profile.getTenantId(), ContentType.LANGUAGE, profile.getId(), text);
        } else {
            embeddingService.deleteEmbedding(profile.getTenantId(), ContentType.LANGUAGE, profile.getId());
            chunkingService.deleteChunks(profile.getTenantId(), ContentType.LANGUAGE, profile.getId());
        }

        // Spec 051 — "who are you outside LinkedIn?" indexed as its own content type.
        // Separate from PROFILE_SUMMARY on purpose: it must arrive in the context under
        // its own BEYOND_WORK label so the system prompt can apply the narrower rule
        // (answer only when asked, never volunteer). Folded into the summary it would
        // be indistinguishable from the professional pitch.
        if (profile.getDeletedAt() == null
                && profile.getBeyondWork() != null && !profile.getBeyondWork().isBlank()) {
            String text = formatBeyondWorkText(profile);
            embeddingService.generateEmbedding(profile.getTenantId(), ContentType.BEYOND_WORK, profile.getId(), text);
            chunkingService.chunkAndStore(profile.getTenantId(), ContentType.BEYOND_WORK, profile.getId(), text);
        } else {
            // Clearing the field must remove the vectors too, otherwise a retracted
            // answer keeps surfacing in chat long after the candidate deleted it.
            embeddingService.deleteEmbedding(profile.getTenantId(), ContentType.BEYOND_WORK, profile.getId());
            chunkingService.deleteChunks(profile.getTenantId(), ContentType.BEYOND_WORK, profile.getId());
        }
    }

    public static String formatSkillText(UserSkill skill) {
        String skillName = skill.getSkill() != null ? skill.getSkill().getName() : "Unknown";
        String category = skill.getSkill() != null ? skill.getSkill().getCategory() : "General";
        String confidence = skill.getConfidenceLevel() != null ? skill.getConfidenceLevel() : "MEDIUM";
        String proficiencyLabel = switch (skill.getProficiencyDepth()) {
            case 5 -> "5/5 (Expert level)";
            case 4 -> "4/5 (Advanced level)";
            case 3 -> "3/5 (Intermediate level)";
            case 2 -> "2/5 (Beginner level)";
            case 1 -> "1/5 (Novice level)";
            default -> skill.getProficiencyDepth() + "/5";
        };
        return "Skill: %s - Category: %s - %d years of experience - Proficiency: %s - Confidence: %s".formatted(
                skillName, category, skill.getYearsOfExperience(), proficiencyLabel, confidence);
    }

    public static String formatStoryText(Story story) {
        return "%s. Situation: %s. Task: %s. Action: %s. Result: %s".formatted(
                story.getTitle(),
                story.getSituation(),
                story.getTask(),
                story.getAction(),
                story.getResult());
    }

    public static String formatProjectText(ExperienceProject project) {
        String techStack = project.getTechStack() != null ? String.join(", ", project.getTechStack()) : "";
        StringBuilder sb = new StringBuilder();
        sb.append("Project: ").append(project.getTitle()).append(". ");
        if (project.getContext() != null && !project.getContext().isBlank()) {
            sb.append(project.getContext()).append(" ");
        }
        if (project.getRole() != null && !project.getRole().isBlank()) {
            sb.append("Role: ").append(project.getRole()).append(". ");
        }
        if (project.getTeamSize() != null && project.getTeamSize() > 0) {
            sb.append("Team size: ").append(project.getTeamSize()).append(". ");
        }
        if (!techStack.isBlank()) {
            sb.append("Technologies: ").append(techStack).append(". ");
        }
        if (project.getArchitectureType() != null && !project.getArchitectureType().isBlank()) {
            sb.append("Architecture: ").append(project.getArchitectureType()).append(". ");
        }
        if (project.getOutcomes() != null && !project.getOutcomes().isBlank()) {
            sb.append("Outcomes: ").append(project.getOutcomes());
        }
        return sb.toString().trim();
    }

    public static String formatJobText(JobExperience job) {
        String endDate = job.getEndDate() != null ? job.getEndDate().toString() : "present";
        StringBuilder sb = new StringBuilder();
        sb.append("Work Experience: ").append(job.getCompany());
        sb.append(" - ").append(job.getRole());
        sb.append(" (").append(job.getStartDate().toString()).append(" to ").append(endDate).append(")");
        if (job.getLocation() != null && !job.getLocation().isBlank()) {
            sb.append(". Location: ").append(job.getLocation());
        }
        if (job.getEmploymentType() != null && !job.getEmploymentType().isBlank()) {
            sb.append(". Type: ").append(job.getEmploymentType());
        }
        if (job.getResponsibilities() != null && !job.getResponsibilities().isBlank()) {
            sb.append(". Responsibilities: ").append(job.getResponsibilities());
        }
        if (job.getAchievements() != null && !job.getAchievements().isBlank()) {
            sb.append(". Key achievements: ").append(job.getAchievements());
        }
        if (job.getWorkLanguage() != null && !job.getWorkLanguage().isBlank()) {
            sb.append(". Work Language: ").append(job.getWorkLanguage());
        }
        return sb.toString();
    }

    public static String formatEducationText(Education education) {
        StringBuilder sb = new StringBuilder();
        sb.append("Education: ").append(education.getInstitution());
        sb.append(" - ").append(education.getDegree());
        if (education.getFieldOfStudy() != null && !education.getFieldOfStudy().isBlank()) {
            sb.append(" in ").append(education.getFieldOfStudy());
        }
        if (education.getStartDate() != null) {
            sb.append(" (").append(education.getStartDate());
            sb.append(" to ").append(education.getEndDate()).append(")");
        }
        if (education.getNotes() != null && !education.getNotes().isBlank()) {
            sb.append(". ").append(education.getNotes());
        }
        return sb.toString();
    }

    public static String formatJobPostingText(JobPosting job) {
        StringBuilder sb = new StringBuilder();
        sb.append("Job Posting: ").append(job.getTitle());
        if (job.getSeniority() != null && !job.getSeniority().isBlank()) {
            sb.append(" - Seniority: ").append(job.getSeniority());
        } else if (job.getExperienceLevel() != null && !job.getExperienceLevel().isBlank()) {
            sb.append(" - Level: ").append(job.getExperienceLevel());
        }
        if (job.getRoleFamily() != null && !job.getRoleFamily().isBlank()) {
            sb.append(". Role family: ").append(job.getRoleFamily());
        }
        if (job.getLocation() != null && !job.getLocation().isBlank()) {
            sb.append(". Location: ").append(job.getLocation());
        }
        if (job.getWorkModel() != null && !job.getWorkModel().isBlank()) {
            sb.append(". Work model: ").append(job.getWorkModel());
        }
        if (job.getDescription() != null && !job.getDescription().isBlank()) {
            sb.append(". Description: ").append(job.getDescription());
        }
        if (job.getRequirements() != null && !job.getRequirements().isBlank()) {
            sb.append(". Requirements: ").append(job.getRequirements());
        }
        if (job.getRequiredSkills() != null && !job.getRequiredSkills().isEmpty()) {
            sb.append(". Required skills: ").append(String.join(", ", job.getRequiredSkills()));
        }
        if (job.getNiceToHaveSkills() != null && !job.getNiceToHaveSkills().isEmpty()) {
            sb.append(". Nice-to-have skills: ").append(String.join(", ", job.getNiceToHaveSkills()));
        }
        if (job.getPrimaryStack() != null && !job.getPrimaryStack().isEmpty()) {
            sb.append(". Primary stack: ").append(String.join(", ", job.getPrimaryStack()));
        }
        if (job.getBenefits() != null && !job.getBenefits().isBlank()) {
            sb.append(". Benefits: ").append(job.getBenefits());
        }
        return sb.toString();
    }

    public static String formatLanguageText(Profile profile) {
        return "Languages spoken: " + String.join(", ", profile.getLanguages());
    }

    /**
     * Spec 051 — embedding text for the beyond-work answer.
     *
     * <p>The lead-in words ("outside work", "personal", "hobbies") are deliberate:
     * retrieval is semantic, so they are what makes a visitor asking "what does he do
     * outside work?" match this chunk while a question about architecture does not.
     * That semantic distance is the first half of "only when the question brings it
     * up" — the system-prompt rule is the second.
     */
    public static String formatBeyondWorkText(Profile profile) {
        return "Outside work / personal life / hobbies and interests of "
            + profile.getFullName() + ", in their own words: "
            + profile.getBeyondWork();
    }

    public static String formatProfileSummaryText(Profile profile) {
        StringBuilder sb = new StringBuilder();
        sb.append("Professional Summary for ").append(profile.getFullName()).append(": ");
        if (profile.getHeadline() != null && !profile.getHeadline().isBlank()) {
            sb.append(profile.getHeadline()).append(". ");
        }
        if (profile.getSummary() != null && !profile.getSummary().isBlank()) {
            sb.append(profile.getSummary());
        }
        if (profile.getLocation() != null && !profile.getLocation().isBlank()) {
            sb.append(" Location: ").append(profile.getLocation()).append(".");
        }
        List<String> languages = profile.getLanguages();
        if (languages != null && !languages.isEmpty()) {
            sb.append(" Languages: ").append(String.join(", ", languages)).append(".");
        }
        return sb.toString();
    }
}
