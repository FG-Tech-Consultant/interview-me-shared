package com.interviewme.service;

import com.interviewme.dto.job.JobFitChatRequest;
import com.interviewme.dto.job.JobFitChatResponse;
import com.interviewme.model.JobExperience;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.model.User;
import com.interviewme.model.UserSkill;
import com.interviewme.repository.JobExperienceRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.repository.UserSkillRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One-click fit assessment for a candidate that already has an Interview Me
 * account. Reads the authenticated user's Profile + Skills + Experience and
 * synthesizes a candidate context message that gets fed straight into
 * {@link JobFitChatService} so the same JobFit AI surface produces a fit
 * score from real CV data instead of free-form chat input.
 *
 * <p>This avoids the friction of typing a self-description for users who
 * already invested in filling out their profile, while keeping the AI
 * scoring path identical (same prompt, same parsing, same FitScore record).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobFitFromProfileService {

    private final ProfileRepository profileRepository;
    private final JobExperienceRepository jobExperienceRepository;
    private final UserSkillRepository userSkillRepository;
    private final SkillRepository skillRepository;
    private final JobFitChatService jobFitChatService;

    @Transactional
    public JobFitChatResponse computeFit(User user, String jobSlug) {
        return computeFit(user, jobSlug, null);
    }

    /**
     * Agent A locale-aware variant — forwards the caller's
     * {@code Accept-Language} header so the LLM's recommendation /
     * narrative text matches the user's UI language when their
     * {@code profile.locale} is blank.
     */
    @Transactional
    public JobFitChatResponse computeFit(User user, String jobSlug, String acceptLanguage) {
        Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(user.getId())
            .orElseThrow(() -> new IllegalStateException(
                "Authenticated user has no profile yet. Build one first."));

        String context = buildCandidateContext(user, profile);
        log.info("JobFit-from-profile userId={} profileId={} jobSlug={} contextLen={}",
            user.getId(), profile.getId(), jobSlug, context.length());

        // Use the immediate-score variant: the candidate's full profile is in
        // the user message, so the LLM should score on the very first response
        // instead of falling back to the 2-3-exchange conversational rule (which
        // would return fitScore=null and break the one-click promise).
        return jobFitChatService.chatForUserImmediateScore(jobSlug,
            new JobFitChatRequest(context, null), user.getId(), acceptLanguage);
    }

    private String buildCandidateContext(User user, Profile profile) {
        StringBuilder sb = new StringBuilder();
        sb.append("Here is my background — please assess my fit for this role:\n\n");

        sb.append("Name: ").append(profile.getFullName()).append("\n");
        if (profile.getHeadline() != null && !profile.getHeadline().isBlank()) {
            sb.append("Headline: ").append(profile.getHeadline()).append("\n");
        }
        if (profile.getLocation() != null && !profile.getLocation().isBlank()) {
            sb.append("Location: ").append(profile.getLocation()).append("\n");
        }
        sb.append("\n");

        if (profile.getSummary() != null && !profile.getSummary().isBlank()) {
            sb.append("## Summary\n").append(profile.getSummary()).append("\n\n");
        }

        appendSkills(sb, profile.getId());
        appendExperience(sb, profile.getId());

        sb.append("\nBased on this profile, please calculate my fit score for the role and "
            + "explain which of my skills match and which gaps I'd need to bridge.");
        return sb.toString();
    }

    private void appendSkills(StringBuilder sb, Long profileId) {
        List<UserSkill> userSkills = userSkillRepository
            .findByProfileIdAndDeletedAtIsNullOrderBySkill_CategoryAscSkill_NameAsc(profileId);
        if (userSkills.isEmpty()) return;

        Map<Long, Skill> byId = skillRepository.findAllById(
                userSkills.stream().map(UserSkill::getSkillId).toList()
            ).stream()
            .collect(Collectors.toMap(Skill::getId, s -> s));

        Map<String, List<UserSkill>> byCategory = userSkills.stream()
            .collect(Collectors.groupingBy(us -> {
                Skill sk = byId.get(us.getSkillId());
                return sk != null && sk.getCategory() != null ? sk.getCategory() : "Other";
            }));

        sb.append("## Skills\n");
        byCategory.forEach((category, items) -> {
            sb.append("- ").append(category).append(": ");
            String list = items.stream()
                .map(us -> {
                    Skill sk = byId.get(us.getSkillId());
                    String name = sk != null ? sk.getName() : "(unknown)";
                    Integer years = us.getYearsOfExperience();
                    return years != null && years > 0 ? name + " (" + years + "y)" : name;
                })
                .collect(Collectors.joining(", "));
            sb.append(list).append("\n");
        });
        sb.append("\n");
    }

    private void appendExperience(StringBuilder sb, Long profileId) {
        List<JobExperience> jobs = jobExperienceRepository
            .findByProfileIdAndDeletedAtIsNullOrderByStartDateDesc(profileId);
        if (jobs.isEmpty()) return;

        sb.append("## Experience\n");
        // Cap at 5 most recent to keep the prompt focused — older roles add
        // little marginal signal vs. cost.
        jobs.stream().limit(5).forEach(job -> {
            sb.append("- ").append(job.getRole()).append(" at ").append(job.getCompany());
            String start = job.getStartDate() != null ? job.getStartDate().toString() : "";
            String end = job.getIsCurrent() != null && job.getIsCurrent()
                ? "present"
                : (job.getEndDate() != null ? job.getEndDate().toString() : "");
            if (!start.isEmpty() || !end.isEmpty()) {
                sb.append(" (").append(start);
                if (!end.isEmpty()) sb.append(" – ").append(end);
                sb.append(")");
            }
            sb.append("\n");
            if (job.getResponsibilities() != null && !job.getResponsibilities().isBlank()) {
                String trimmed = job.getResponsibilities();
                if (trimmed.length() > 280) trimmed = trimmed.substring(0, 280) + "…";
                sb.append("  ").append(trimmed.replace("\n", " ")).append("\n");
            }
        });
        sb.append("\n");
    }
}
