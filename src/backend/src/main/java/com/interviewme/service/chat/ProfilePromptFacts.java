package com.interviewme.service.chat;

import com.interviewme.model.JobExperience;
import com.interviewme.model.Profile;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Spec 053 C-003 — the candidate fields the profile-chat system prompt renders. A plain
 * value so the prompt assembler (and its golden contract test) needs no JPA entity.
 *
 * @param careerIndex Spec 054 — every public position, most recent first (the CAREER INDEX block);
 *                    empty = no block
 */
public record ProfilePromptFacts(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        List<CareerPosition> careerIndex
) {
    public ProfilePromptFacts {
        languages = languages == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(languages));
        careerIndex = careerIndex == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(careerIndex));
    }

    /** Facts without a career index (no CAREER INDEX block). */
    public ProfilePromptFacts(String fullName, String headline, String summary, String location,
                              List<String> languages) {
        this(fullName, headline, summary, location, languages, List.of());
    }

    public static ProfilePromptFacts from(Profile profile) {
        return from(profile, List.of());
    }

    /** Spec 054 — {@code publicJobs}: the profile's public positions, in the repository's order. */
    public static ProfilePromptFacts from(Profile profile, List<JobExperience> publicJobs) {
        return new ProfilePromptFacts(profile.getFullName(), profile.getHeadline(),
                profile.getSummary(), profile.getLocation(), profile.getLanguages(),
                CareerPosition.fromJobs(publicJobs));
    }

    /**
     * Spec 054 — one CAREER INDEX line: {@code - Company — Role (2024-10 – present)}. {@code start}
     * and {@code end} are {@code yyyy-MM}, {@code "?"} (no date) or {@code "present"} (current or no
     * end date), exactly as main's {@code ChatService.appendCareerIndex} formats them.
     */
    public record CareerPosition(String company, String role, String start, String end) {

        public static CareerPosition of(JobExperience job) {
            return new CareerPosition(job.getCompany(), job.getRole(), yearMonth(job.getStartDate()),
                    Boolean.TRUE.equals(job.getIsCurrent()) || job.getEndDate() == null
                            ? "present" : yearMonth(job.getEndDate()));
        }

        public static List<CareerPosition> fromJobs(List<JobExperience> jobs) {
            if (jobs == null || jobs.isEmpty()) {
                return List.of();
            }
            return jobs.stream().map(CareerPosition::of).toList();
        }

        private static String yearMonth(LocalDate date) {
            return date == null ? "?" : YearMonth.from(date).toString();
        }
    }
}
