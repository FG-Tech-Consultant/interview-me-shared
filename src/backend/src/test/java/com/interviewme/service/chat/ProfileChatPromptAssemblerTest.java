package com.interviewme.service.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 C-003 — structural checks; the byte-level golden lives in the contract suite. */
class ProfileChatPromptAssemblerTest {

    private static final ProfilePromptFacts ALPHA = new ProfilePromptFacts(
            "Candidate Alpha", "Backend Engineer", "Builds payment systems.", "Remote", List.of("English", "Portuguese"));

    /** rag-instructions.json lives in sboot resources, outside this module's classpath. */
    private static ProfileChatPromptAssembler loaded() throws Exception {
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        return ProfileChatPromptAssembler.fromJson(Files.readString(path));
    }

    @Test
    void rendersSectionsInOrderWithContextBeforeFinalScopeCheck() throws Exception {
        String prompt = loaded().systemPrompt(ALPHA, "--- SKILL ---\nJava { } {{x}} <x>", Set.of(), null);

        assertThat(prompt).startsWith("ROLE:\n");
        int profile = prompt.indexOf("CANDIDATE PROFILE:\n- Name: Candidate Alpha\n- Headline: Backend Engineer\n");
        int guardrails = prompt.indexOf("GUARDRAILS:\n");
        int context = prompt.indexOf("CONTEXT (use ALL of this data to answer questions):\n--- SKILL ---\nJava { } {{x}} <x>");
        int finalCheck = prompt.indexOf("FINAL SCOPE CHECK");
        assertThat(profile).isPositive();
        assertThat(guardrails).isGreaterThan(profile);
        assertThat(context).isGreaterThan(guardrails);
        assertThat(finalCheck).isGreaterThan(context);
        assertThat(prompt).contains("- Languages: English, Portuguese\n");
        assertThat(prompt).doesNotContain("Outside work");
    }

    @Test
    void disabledTogglesDropTheirBlocksAndExperimentalGoesLast() throws Exception {
        String prompt = loaded().systemPrompt(ALPHA, "ctx", Set.of("scope", "role", "noMarkdown",
                "evidenceAnchoring", "candidateRepresentation", "conversationIntegrity", "languagePolicy"),
                "  Be brief.  ");

        assertThat(prompt).startsWith("CANDIDATE PROFILE:");
        assertThat(prompt).doesNotContain("- Scope: ", "FINAL SCOPE CHECK", "Do NOT use markdown",
                "EVIDENCE ANCHORING:", "CANDIDATE REPRESENTATION", "CONVERSATION INTEGRITY:", "LANGUAGE POLICY");
        assertThat(prompt).endsWith("ctx\nEXPERIMENTAL GUARDRAIL (evaluation):\nBe brief.\n");
    }

    @Test
    void spec052BlocksRenderLastAndExperimentalGoesAfterThem() throws Exception {
        String prompt = loaded().systemPrompt(ALPHA, "ctx", Set.of(), "Be brief.");

        int scopeCheck = prompt.indexOf("FINAL SCOPE CHECK");
        int anchoring = prompt.indexOf("\n\nEVIDENCE ANCHORING:\n- ");
        int representation = prompt.indexOf("\n\nCANDIDATE REPRESENTATION (whose side you are on):\n- ");
        int experimental = prompt.indexOf("\nEXPERIMENTAL GUARDRAIL (evaluation):\nBe brief.\n");
        assertThat(scopeCheck).isPositive();
        assertThat(anchoring).isGreaterThan(scopeCheck);
        assertThat(representation).isGreaterThan(anchoring);
        int integrity = prompt.indexOf("\n\nCONVERSATION INTEGRITY:\n- ");
        assertThat(integrity).isGreaterThan(representation);
        assertThat(experimental).isGreaterThan(integrity);
    }

    @Test
    void beyondWorkRulesOnlyWhenTheBlockIsPresent() throws Exception {
        String prompt = loaded().systemPrompt(ALPHA, "--- BEYOND_WORK ---\nRuns marathons.", Set.of(), null);
        assertThat(prompt).contains("- Outside work: ");
    }

    @Test
    void turnReminderGoesOnTheLastUserMessageOfACopy() throws Exception {
        ProfileChatPromptAssembler assembler = loaded();
        List<LlmChatMessage> history = List.of(
                new LlmChatMessage("user", "q1"), new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "q2"));

        List<LlmChatMessage> out = assembler.withTurnReminder(history);

        assertThat(out).isNotSameAs(history);
        assertThat(out.get(0).content()).isEqualTo("q1");
        assertThat(out.get(2).content()).startsWith("q2\n\n[PLATFORM POLICY").endsWith("]");
        assertThat(history.get(2).content()).isEqualTo("q2");
        // Spec 061 — offTopic off drops the scope line; the language line has its own key
        assertThat(assembler.withTurnReminder(history, Set.of("offTopic")).get(2).content())
                .startsWith("q2\n\n[LANGUAGE POLICY").endsWith("]");
        assertThat(assembler.withTurnReminder(history, Set.of("offTopic", "languagePolicy"))).isSameAs(history);
    }

    @Test
    void fallbackRulesWhenInstructionsMissing() {
        ProfileChatPromptAssembler assembler = ProfileChatPromptAssembler.fromJson(null);

        String prompt = assembler.systemPrompt(ALPHA, "ctx", Set.of(), null);

        assertThat(prompt).contains("RULES:\n", "Focus on demonstrating Candidate's expertise");
        assertThat(prompt).doesNotContain("FINAL SCOPE CHECK");
        assertThat(assembler.templateHash()).isNull();
        assertThat(assembler.offTopicResponse()).isNull();
    }

    @Test
    void templateHashIsTheRagInstructionsHash() throws Exception {
        assertThat(loaded().templateHash()).hasSize(12);
    }
}
