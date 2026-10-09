package com.interviewme.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.event.ContentChangedEventListener;
import com.interviewme.model.Profile;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 051 — the two halves of "only when the question brings it up".
 *
 * <p>Half one is semantic: the indexed text leads with words a personal question
 * matches and a professional one does not, so retrieval simply will not surface the
 * block for "what's his stack?". Half two is the system prompt: the exception is
 * stated only when the block is actually present in the assembled context.
 */
class BeyondWorkContextTest {

    // ------------------------------------------------------------------
    // context detection — gates whether the exception is stated at all
    // ------------------------------------------------------------------

    @Test
    void detectsTheBeyondWorkBlockInRetrievedContext() {
        String context = """
            --- SKILL ---
            Java, 10 years

            --- BEYOND_WORK ---
            Outside work / personal life / hobbies and interests of Ana, in their own words: I run.
            """;
        assertThat(ProfileChatPromptAssembler.hasBeyondWorkBlock(context)).isTrue();
    }

    /**
     * A professional-only retrieval must NOT trigger the exception. If it did, the
     * model would be told a personal exception applies with no personal material to
     * back it — an open invitation to improvise one.
     */
    @Test
    void professionalOnlyContextDoesNotTriggerTheException() {
        String context = """
            --- SKILL ---
            Java, 10 years

            --- PROFILE_SUMMARY ---
            Professional Summary for Ana: Staff Engineer.
            """;
        assertThat(ProfileChatPromptAssembler.hasBeyondWorkBlock(context)).isFalse();
    }

    @Test
    void nullOrEmptyContextDoesNotTriggerTheException() {
        assertThat(ProfileChatPromptAssembler.hasBeyondWorkBlock(null)).isFalse();
        assertThat(ProfileChatPromptAssembler.hasBeyondWorkBlock("")).isFalse();
    }

    /** The candidate merely mentioning the phrase must not forge the block marker. */
    @Test
    void mentioningTheWordsWithoutTheBlockMarkerDoesNotTrigger() {
        String context = """
            --- PROFILE_SUMMARY ---
            Professional Summary for Ana: I talk a lot about BEYOND_WORK balance.
            """;
        assertThat(ProfileChatPromptAssembler.hasBeyondWorkBlock(context)).isFalse();
    }

    // ------------------------------------------------------------------
    // indexed text — makes retrieval match personal questions, not professional ones
    // ------------------------------------------------------------------

    @Test
    void indexedTextLeadsWithPersonalCuesAndKeepsTheAnswer() {
        Profile profile = new Profile();
        profile.setFullName("Ana Souza");
        profile.setBeyondWork("I run marathons and play bass in a Rush cover band.");

        String text = ContentChangedEventListener.formatBeyondWorkText(profile);

        assertThat(text)
            .contains("Outside work")
            .contains("hobbies")
            .contains("Ana Souza")
            .contains("I run marathons and play bass in a Rush cover band.");
    }

    // ------------------------------------------------------------------
    // the guardrail itself
    // ------------------------------------------------------------------


    /**
     * Loads rag-instructions.json.
     *
     * <p>It lives in {@code sboot/src/main/resources}, which is not on this module's
     * test classpath (same module boundary that hid the missing {@code taskExecutor}
     * bean). Tries the classpath first so this keeps working if the resource ever
     * moves, then falls back to the sibling module on disk.
     */
    private static JsonNode instructions() throws Exception {
        var stream = BeyondWorkContextTest.class.getClassLoader()
            .getResourceAsStream("rag-instructions.json");
        if (stream != null) {
            try (stream) {
                return new ObjectMapper().readTree(stream);
            }
        }
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        return new ObjectMapper().readTree(Files.readString(path));
    }

    @Test
    void guardrailDefinitionCarriesEveryRuleTheSystemPromptRenders() throws Exception {
        JsonNode beyondWork = instructions().at("/guardrails/beyond_work");

        assertThat(beyondWork.isMissingNode()).isFalse();
        // ProfileChatPromptAssembler reads exactly these four; a rename would silently render "".
        assertThat(beyondWork.at("/rule").asText()).isNotBlank();
        assertThat(beyondWork.at("/never_volunteer").asText()).isNotBlank();
        assertThat(beyondWork.at("/stay_literal").asText()).isNotBlank();
        assertThat(beyondWork.at("/still_forbidden").asText()).isNotBlank();
    }

    /** The rule has to name the literal marker, or the model cannot locate the block. */
    @Test
    void guardrailRuleNamesTheContextMarker() throws Exception {
        assertThat(instructions().at("/guardrails/beyond_work/rule").asText())
            .contains("--- BEYOND_WORK ---");
    }

    /**
     * The exception must not quietly become a general relaxation: it has to keep
     * deferring to personal_data and blocked_topics.
     */
    @Test
    void guardrailKeepsTheHardBansIntact() throws Exception {
        String stillForbidden = instructions().at("/guardrails/beyond_work/still_forbidden").asText();

        assertThat(stillForbidden).contains("personal_data");
        assertThat(stillForbidden).contains("blocked_topics");
    }
}
