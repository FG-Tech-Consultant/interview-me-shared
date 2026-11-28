package com.interviewme.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.model.JobExperience;
import com.interviewme.model.Profile;
import com.interviewme.service.ChatLanguagePolicy;
import com.interviewme.service.chat.ProfilePromptFacts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * Spec 053 REQ-006 — shared inputs of the backend contract tests: the real
 * {@code rag-instructions.json} (it lives in {@code sboot} resources, outside this
 * module's classpath, so it is read from the source tree) and the synthetic candidate.
 *
 * <p>Byte-identical on every branch.
 */
public final class ContractInstructions {

    /** Synthetic candidate of tenant 1 (no real person). */
    public static final ProfilePromptFacts ALPHA = new ProfilePromptFacts(
            "Candidate Alpha", "Backend Engineer at acme-widgets", "Builds Kafka streaming pipelines.",
            "Remote", List.of("English", "Portuguese"));

    /**
     * Spec 054 — the same synthetic candidate with three public positions (most recent first, as the
     * repository returns them): a current one, a closed one, and one without dates.
     */
    public static final ProfilePromptFacts ALPHA_WITH_CAREER = ProfilePromptFacts.from(alphaProfile(), List.of(
            job("globex-labs", "Principal Engineer", LocalDate.of(2024, 7, 1), null, true),
            job("acme-widgets", "Staff Engineer", LocalDate.of(2019, 3, 15), LocalDate.of(2024, 6, 30), false),
            job("initech", "Software Engineer", null, null, false)));

    private static final ObjectMapper JSON = new ObjectMapper();

    private ContractInstructions() {
    }

    private static Profile alphaProfile() {
        Profile profile = new Profile();
        profile.setFullName(ALPHA.fullName());
        profile.setHeadline(ALPHA.headline());
        profile.setSummary(ALPHA.summary());
        profile.setLocation(ALPHA.location());
        profile.setLanguages(ALPHA.languages());
        return profile;
    }

    private static JobExperience job(String company, String role, LocalDate start, LocalDate end, boolean current) {
        JobExperience job = new JobExperience();
        job.setCompany(company);
        job.setRole(role);
        job.setStartDate(start);
        job.setEndDate(end);
        job.setIsCurrent(current);
        return job;
    }

    /** Raw text of {@code sboot/src/main/resources/rag-instructions.json}. */
    public static String raw() {
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException("rag-instructions.json not found from " + Path.of("").toAbsolutePath(), e);
        }
    }

    /**
     * {@link #at(String)} with the Spec 061 placeholder replaced by the unsupported-language refusal,
     * as the text reaches the prompt.
     */
    public static String filled(String pointer) {
        return ChatLanguagePolicy.fill(at(pointer), at("/guardrails/language_policy/unsupported_language_response"));
    }

    /** Spec 061 — the language line of the sandwich reminder, as appended (refusal filled in). */
    public static String languageReminder() {
        return filled("/guardrails/language_policy/user_turn_reminder");
    }

    /**
     * The full sandwich reminder with every guardrail on: the scope reminder, one space, then the
     * Spec 061 language reminder.
     */
    public static String turnReminder() {
        return at("/guardrails/user_turn_reminder") + " " + languageReminder();
    }

    /** One text value of the instructions, by JSON pointer (e.g. {@code /guardrails/off_topic_response}). */
    public static String at(String pointer) {
        try {
            JsonNode root = JSON.readTree(raw());
            return root.at(pointer).asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
