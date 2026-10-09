package com.interviewme.contract;

import com.interviewme.contract.support.StructuredFixtures;
import com.interviewme.dto.job.AiJobDescriptionResponse;
import com.interviewme.dto.linkedin.DraftResponse;
import com.interviewme.dto.skill.SkillDto;
import com.interviewme.linkedin.dto.LinkedInLlmResult;
import com.interviewme.linkedin.model.ProfileSection;
import com.interviewme.salary.dto.SalarySuggestion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Spec 053 REQ-006 — structured-output parsing of every non-chat LLM caller. For each
 * caller the same raw model reply (bare, fenced, prose-wrapped, garbage) yields the same
 * domain object or the same fallback on every branch, whatever the branch uses to get
 * structured output from the model.
 */
class StructuredOutputContractTest {

    // ── salary suggestion ───────────────────────────────────────────────────

    @Nested
    class Salary {
        static final String JSON = "{\"currency\":\"brl\",\"min\":15000,\"max\":22000,\"reasoning\":\"synthetic market data\"}";

        @Test
        void bareJson() {
            assertLlm(StructuredFixtures.salary(JSON));
        }

        @Test
        void fencedJson() {
            assertLlm(StructuredFixtures.salary("```json\n" + JSON + "\n```"));
        }

        @Test
        void proseWrappedJson() {
            assertLlm(StructuredFixtures.salary("Here is the estimate you asked for: " + JSON + " Hope it helps."));
        }

        @Test
        void garbage_fallsBackToManualEntry() {
            SalarySuggestion s = StructuredFixtures.salary("I cannot estimate a salary for that role.");

            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.FALLBACK);
            assertThat(s.reasoning()).isEqualTo("LLM response unparseable — manual entry required");
            assertThat(s.min()).isNull();
        }

        @Test
        void missingCurrency_fallsBack() {
            SalarySuggestion s = StructuredFixtures.salary("{\"min\":15000,\"max\":22000}");

            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.FALLBACK);
            assertThat(s.reasoning()).isEqualTo("LLM response unparseable — manual entry required");
        }

        @Test
        void outOfBounds_fallsBack() {
            SalarySuggestion s = StructuredFixtures.salary("{\"currency\":\"BRL\",\"min\":1000,\"max\":90000}");

            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.FALLBACK);
            assertThat(s.reasoning()).isEqualTo("LLM response out of bounds — manual entry required");
        }

        @Test
        void llmDown_fallsBack() {
            SalarySuggestion s = StructuredFixtures.salary(null);

            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.FALLBACK);
            assertThat(s.reasoning()).isEqualTo("LLM call failed — manual entry required");
        }

        private void assertLlm(SalarySuggestion s) {
            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.LLM);
            assertThat(s.currency()).isEqualTo("BRL");
            assertThat(s.min()).isEqualTo(15000);
            assertThat(s.max()).isEqualTo(22000);
            assertThat(s.reasoning()).isEqualTo("synthetic market data");
            assertThat(s.fromCache()).isFalse();
        }
    }

    // ── job description ─────────────────────────────────────────────────────

    @Nested
    class JobPosting {
        static final String TAGGED = """
                [DESCRIPTION]
                acme-widgets is hiring a Backend Engineer.
                [/DESCRIPTION]
                [REQUIREMENTS]
                - Java
                - Kafka
                [/REQUIREMENTS]
                [BENEFITS]
                - Remote work
                [/BENEFITS]
                [SUGGESTED_SKILLS: Java, Kafka , Spring Boot]
                [NICE_TO_HAVE:Kubernetes,]
                """;

        @Test
        void taggedSections() {
            AiJobDescriptionResponse r = StructuredFixtures.jobPosting(TAGGED);

            assertThat(r.source()).isEqualTo(AiJobDescriptionResponse.Source.LLM);
            assertThat(r.description()).isEqualTo("acme-widgets is hiring a Backend Engineer.");
            assertThat(r.requirements()).isEqualTo("- Java\n- Kafka");
            assertThat(r.benefits()).isEqualTo("- Remote work");
            assertThat(r.suggestedSkills()).containsExactly("Java", "Kafka", "Spring Boot");
            assertThat(r.suggestedNiceToHave()).containsExactly("Kubernetes");
        }

        @Test
        void proseAroundTheTags() {
            AiJobDescriptionResponse r = StructuredFixtures.jobPosting("Sure! Here it is.\n" + TAGGED + "\nGood luck.");

            assertThat(r.description()).isEqualTo("acme-widgets is hiring a Backend Engineer.");
            assertThat(r.suggestedSkills()).containsExactly("Java", "Kafka", "Spring Boot");
        }

        @Test
        void untaggedReply_becomesTheDescription() {
            AiJobDescriptionResponse r = StructuredFixtures.jobPosting("A plain description without tags.");

            assertThat(r.source()).isEqualTo(AiJobDescriptionResponse.Source.LLM);
            assertThat(r.description()).isEqualTo("A plain description without tags.");
            assertThat(r.requirements()).isEmpty();
            assertThat(r.benefits()).isEmpty();
            assertThat(r.suggestedSkills()).isEmpty();
            assertThat(r.suggestedNiceToHave()).isEmpty();
        }

        @Test
        void llmDown_fallsBack() {
            AiJobDescriptionResponse r = StructuredFixtures.jobPosting(null);

            assertThat(r.source()).isEqualTo(AiJobDescriptionResponse.Source.FALLBACK);
            assertThat(r.reason()).isEqualTo("AI temporarily unavailable — please write the description manually");
            assertThat(r.description()).isNull();
        }
    }

    // ── skill extraction ────────────────────────────────────────────────────

    @Nested
    class Skills {
        static final String ARRAY = "[{\"name\":\"Java\",\"category\":\"Programming Languages\"},"
                + "{\"name\":\" Kafka \",\"category\":\"Data & AI\"},{\"name\":\"Teamwork\"},{\"name\":\"  \"}]";

        @Test
        void bareArray() {
            assertSkills(StructuredFixtures.skills(ARRAY));
        }

        @Test
        void fencedArray() {
            assertSkills(StructuredFixtures.skills("```json\n" + ARRAY + "\n```"));
        }

        @Test
        void proseWrappedArray() {
            assertSkills(StructuredFixtures.skills("Here are the skills I found: " + ARRAY + " That's all."));
        }

        @Test
        void garbage_isNoSkills() {
            assertThat(StructuredFixtures.skills("I could not find any skills.")).isEmpty();
        }

        @Test
        void malformedArray_isNoSkills() {
            assertThat(StructuredFixtures.skills("[{\"name\": Java}]")).isEmpty();
        }

        @Test
        void llmDown_isNoSkills() {
            assertThat(StructuredFixtures.skills(null)).isEmpty();
        }

        private void assertSkills(List<SkillDto> skills) {
            assertThat(skills).extracting(SkillDto::name, SkillDto::category).containsExactly(
                    tuple("Java", "Programming Languages"),
                    tuple("Kafka", "Data & AI"),
                    tuple("Teamwork", "Other"));
        }
    }

    // ── LinkedIn profile scoring ────────────────────────────────────────────

    @Nested
    class LinkedInScore {
        static final String JSON = "{\"overallScore\": 140, \"sections\": ["
                + "{\"sectionName\":\"HEADLINE\",\"score\":80,\"explanation\":\"Clear.\",\"suggestion\":\"Add a metric.\"},"
                + "{\"sectionName\":\"ABOUT\",\"score\":-5}]}";

        @Test
        void bareJson() {
            assertScored(StructuredFixtures.linkedInScore(JSON));
        }

        @Test
        void fencedJson() {
            assertScored(StructuredFixtures.linkedInScore("```json\n" + JSON + "\n```"));
        }

        @Test
        void module30Format() {
            LinkedInLlmResult r = StructuredFixtures.linkedInScore("{\"scores\": {\"overall\": 72.6}, \"sections\": []}");

            assertThat(r.overallScore()).isEqualTo(72);
            assertThat(r.sections()).hasSize(ProfileSection.values().length)
                    .allSatisfy(s -> assertThat(s.score()).isZero());
        }

        @Test
        void proseWrappedJson_fallsBack() {
            assertFallback(StructuredFixtures.linkedInScore("Here is the analysis: " + JSON));
        }

        @Test
        void garbage_fallsBack() {
            assertFallback(StructuredFixtures.linkedInScore("Unable to analyse this profile."));
        }

        private void assertScored(LinkedInLlmResult r) {
            assertThat(r.overallScore()).isEqualTo(100);
            assertThat(r.sections()).hasSize(ProfileSection.values().length);
            assertThat(r.sections().get(0)).isEqualTo(
                    new LinkedInLlmResult.SectionResult("HEADLINE", 80, "Clear.", "Add a metric."));
            assertThat(r.sections().get(1)).isEqualTo(new LinkedInLlmResult.SectionResult(
                    "ABOUT", 0, "No explanation available", "No suggestion available"));
            assertThat(r.sections().subList(2, r.sections().size()))
                    .extracting(LinkedInLlmResult.SectionResult::sectionName)
                    .containsExactly(Arrays.stream(ProfileSection.values()).map(Enum::name)
                            .filter(n -> !n.equals("HEADLINE") && !n.equals("ABOUT")).toArray(String[]::new));
            assertThat(r.sections().get(2).explanation()).isEqualTo("Section not analyzed");
        }

        private void assertFallback(LinkedInLlmResult r) {
            assertThat(r.overallScore()).isZero();
            assertThat(r.sections()).hasSize(ProfileSection.values().length)
                    .allSatisfy(s -> assertThat(s.explanation())
                            .isEqualTo("Unable to analyze this section due to a processing error"));
        }
    }

    // ── LinkedIn inbox draft ────────────────────────────────────────────────

    @Nested
    class LinkedInDraft {
        static final String JSON = "{\"category\":\"recruiter\",\"suggestedReply\":\"Thanks, happy to talk.\"}";

        @Test
        void bareJson() {
            DraftResponse d = StructuredFixtures.linkedInDraft(JSON);

            assertThat(d.category()).isEqualTo("RECRUITER");
            assertThat(d.suggestedReply()).isEqualTo("Thanks, happy to talk.");
        }

        @Test
        void fencedJson() {
            DraftResponse d = StructuredFixtures.linkedInDraft("```json\n" + JSON + "\n```");

            assertThat(d.category()).isEqualTo("RECRUITER");
            assertThat(d.suggestedReply()).isEqualTo("Thanks, happy to talk.");
        }

        @Test
        void unknownCategory_isOther() {
            DraftResponse d = StructuredFixtures.linkedInDraft("{\"category\":\"PARTNER\",\"suggestedReply\":\"Hello.\"}");

            assertThat(d.category()).isEqualTo("OTHER");
            assertThat(d.suggestedReply()).isEqualTo("Hello.");
        }

        @Test
        void proseReply_isKeptVerbatimAsOther() {
            String prose = "Thanks for reaching out, I would love to hear more.";
            DraftResponse d = StructuredFixtures.linkedInDraft(prose);

            assertThat(d.category()).isEqualTo("OTHER");
            assertThat(d.suggestedReply()).isEqualTo(prose);
        }
    }
}
