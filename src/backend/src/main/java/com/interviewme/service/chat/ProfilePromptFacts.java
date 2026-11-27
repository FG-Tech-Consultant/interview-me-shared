package com.interviewme.service.chat;

import com.interviewme.model.JobExperience;
import com.interviewme.model.Profile;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Spec 053 C-003 — the candidate fields the profile-chat system prompt renders. A plain
 * value so the prompt assembler (and its golden contract test) needs no JPA entity.
 *
 * <p>Spec 054 — {@code careerIndex}: every public position, most recent first (the rows the
 * public profile page shows), rendered as the CAREER INDEX block. Empty = no block.
 */
public record ProfilePromptFacts(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        List<CareerPosition> careerIndex
) {
    /** Spec 054 — one CAREER INDEX line: {@code - Company — Role (2024-10 – present)}. */
    public record CareerPosition(String company, String role, LocalDate start, LocalDate end, boolean current) {

        public static CareerPosition from(JobExperience job) {
            return new CareerPosition(job.getCompany(), job.getRole(), job.getStartDate(), job.getEndDate(),
                    Boolean.TRUE.equals(job.getIsCurrent()));
        }
    }

    public ProfilePromptFacts {
        languages = languages == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(languages));
        careerIndex = careerIndex == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(careerIndex));
    }

    /** Without a career index (no public positions). */
    public ProfilePromptFacts(String fullName, String headline, String summary, String location,
                              List<String> languages) {
        this(fullName, headline, summary, location, languages, List.of());
    }

    public static ProfilePromptFacts from(Profile profile) {
        return from(profile, List.of());
    }

    /** {@code publicJobs} in the repository's order (most recent first); null = none. */
    public static ProfilePromptFacts from(Profile profile, List<JobExperience> publicJobs) {
        return new ProfilePromptFacts(profile.getFullName(), profile.getHeadline(),
                profile.getSummary(), profile.getLocation(), profile.getLanguages(), positions(publicJobs));
    }

    /** Spec 054 — the CAREER INDEX entries for {@code jobs}, same order; null = none. */
    public static List<CareerPosition> positions(List<JobExperience> jobs) {
        if (jobs == null) return List.of();
        return jobs.stream().map(CareerPosition::from).toList();
    }
}
