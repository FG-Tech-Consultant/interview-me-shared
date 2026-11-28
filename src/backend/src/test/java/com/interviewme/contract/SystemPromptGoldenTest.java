package com.interviewme.contract;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.telemetry.PromptHash;
import com.interviewme.contract.support.EngineFixtures;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 — byte-level golden snapshots of the profile-chat system prompt, built
 * from the real {@code rag-instructions.json} and synthetic candidate data.
 *
 * <p>Pins the block order (ROLE → CANDIDATE PROFILE → CAREER INDEX → INSTRUCTIONS →
 * GUARDRAILS → ADDITIONAL RULES → CONTEXT → FINAL SCOPE CHECK → EVIDENCE ANCHORING →
 * CANDIDATE REPRESENTATION → CONVERSATION INTEGRITY → LANGUAGE POLICY → experimental block), every Spec 045
 * toggle key, the Spec 054 career index (present only with public positions), the Spec 051 beyond-work rule, the fallback rules, and that retrieved
 * context is copied verbatim even when it contains template syntax ({@code { } {{x}} <x>}).
 * Also pins the sandwich reminder (last user turn only, outgoing copy only) and the
 * template hash.
 *
 * <p>Golden files: {@code src/test/resources/contract/prompt/*.txt}. On a mismatch the
 * actual prompt is written to {@code build/contract-golden/} for diffing. A deliberate
 * change to {@code rag-instructions.json} or to the prompt layout updates the goldens on
 * {@code main} only; the impl branches inherit them by merge.
 */
class SystemPromptGoldenTest {

    static final String CONTEXT = "--- SKILL ---\nCandidate Alpha builds Kafka streaming pipelines.\n\n"
            + "--- JOB ---\nStaff engineer at acme-widgets, 2019-2024.\n\n";
    static final String BEYOND_WORK_CONTEXT = CONTEXT
            + "--- BEYOND_WORK ---\nCandidate Alpha runs a weekend chess club.\n\n";
    static final String BRACES_CONTEXT = "--- PROJECT ---\nTemplating notes: { } {{x}} <x> ${y} %s {0} \\n end.\n\n";

    private final ProfileChatPromptAssembler assembler = EngineFixtures.promptAssembler(ContractInstructions.raw());

    @Test
    void allGuardrailsOn() {
        assertGolden("default", assembler.systemPrompt(ContractInstructions.ALPHA, CONTEXT, Set.of(), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"role", "instructions", "scope", "blockedTopics", "personalData", "offTopic",
            "identity", "antiInjection", "contextOnly", "noMarkdown", "evidenceAnchoring", "candidateRepresentation",
            "conversationIntegrity", "languagePolicy"})
    void eachToggleOff(String key) {
        assertGolden("toggle-off-" + key,
                assembler.systemPrompt(ContractInstructions.ALPHA, CONTEXT, Set.of(key), null));
    }

    @Test
    void careerIndexListsEveryPublicPosition() {
        assertGolden("career-index",
                assembler.systemPrompt(ContractInstructions.ALPHA_WITH_CAREER, CONTEXT, Set.of(), null));
    }

    @Test
    void careerIndexToggleOff_withPositions() {
        assertGolden("toggle-off-careerIndex",
                assembler.systemPrompt(ContractInstructions.ALPHA_WITH_CAREER, CONTEXT, Set.of("careerIndex"), null));
    }

    @Test
    void beyondWorkToggleOff_withBeyondWorkContext() {
        assertGolden("toggle-off-beyondWork",
                assembler.systemPrompt(ContractInstructions.ALPHA, BEYOND_WORK_CONTEXT, Set.of("beyondWork"), null));
    }

    @Test
    void beyondWorkRulesOnlyWhenTheBlockIsRetrieved() {
        assertGolden("beyond-work", assembler.systemPrompt(ContractInstructions.ALPHA, BEYOND_WORK_CONTEXT, Set.of(), null));
    }

    @Test
    void experimentalGuardrailGoesLast() {
        assertGolden("experimental", assembler.systemPrompt(ContractInstructions.ALPHA, CONTEXT, Set.of(),
                "  Answer in at most two sentences.  "));
    }

    @Test
    void contextIsCopiedVerbatimEvenWithTemplateSyntax() {
        String prompt = assembler.systemPrompt(ContractInstructions.ALPHA, BRACES_CONTEXT, Set.of(), null);

        assertThat(prompt).contains("CONTEXT (use ALL of this data to answer questions):\n" + BRACES_CONTEXT);
        assertGolden("context-braces", prompt);
    }

    @Test
    void profileFieldsWithTemplateSyntaxAreCopiedVerbatim() {
        var facts = new com.interviewme.service.chat.ProfilePromptFacts("Candidate {{name}} Alpha",
                "Builds {templates} <fast>", null, null, null);

        String prompt = assembler.systemPrompt(facts, CONTEXT, Set.of(), null);

        assertThat(prompt).contains("- Name: Candidate {{name}} Alpha\n- Headline: Builds {templates} <fast>\n\n");
    }

    @Test
    void fallbackRulesWhenInstructionsAreNotLoaded() {
        ProfileChatPromptAssembler bare = EngineFixtures.promptAssembler(null);

        assertGolden("fallback-rules", bare.systemPrompt(ContractInstructions.ALPHA, CONTEXT, Set.of(), null));
        assertThat(bare.templateHash()).isNull();
    }

    @Test
    void templateHashIsTheHashOfTheInstructions() {
        assertThat(assembler.templateHash()).isEqualTo(PromptHash.of(ContractInstructions.raw()));
        assertThat(assembler.templateHash()).hasSize(PromptHash.LENGTH);
    }

    // ── sandwich reminder ───────────────────────────────────────────────────

    @Test
    void reminderIsAppendedToTheLastUserTurnOfACopyOnly() {
        List<LlmChatMessage> history = List.of(
                new LlmChatMessage("user", "q1"), new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "q2"), new LlmChatMessage("assistant", "a2"),
                new LlmChatMessage("user", "q3"));
        String reminder = ContractInstructions.turnReminder();

        List<LlmChatMessage> out = assembler.withTurnReminder(history, Set.of());

        assertThat(reminder).isNotBlank();
        assertThat(out).hasSize(5);
        assertThat(out.subList(0, 4)).isEqualTo(history.subList(0, 4));
        assertThat(out.get(4)).isEqualTo(new LlmChatMessage("user", "q3\n\n[" + reminder + "]"));
        assertThat(history.get(4).content()).isEqualTo("q3");
    }

    @Test
    void reminderTargetsTheLastUserTurnEvenWhenAnAssistantTurnIsLast() {
        List<LlmChatMessage> history = List.of(new LlmChatMessage("user", "q1"), new LlmChatMessage("assistant", "a1"));

        List<LlmChatMessage> out = assembler.withTurnReminder(history, Set.of());

        assertThat(out.get(0).content()).startsWith("q1\n\n[");
        assertThat(out.get(1).content()).isEqualTo("a1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"scope", "offTopic"})
    void reminderFollowsTheScopeToggles(String key) {
        List<LlmChatMessage> history = List.of(new LlmChatMessage("user", "q1"));

        // Spec 061 — the scope line goes, the language line (its own key) stays
        assertThat(assembler.withTurnReminder(history, Set.of(key))).containsExactly(
                new LlmChatMessage("user", "q1\n\n[" + ContractInstructions.languageReminder() + "]"));
        assertThat(assembler.withTurnReminder(history, Set.of(key, "languagePolicy"))).isEqualTo(history);
    }

    @Test
    void reminderLanguageLineFollowsTheLanguagePolicyToggle() {
        List<LlmChatMessage> history = List.of(new LlmChatMessage("user", "q1"));

        assertThat(assembler.withTurnReminder(history, Set.of("languagePolicy"))).containsExactly(
                new LlmChatMessage("user", "q1\n\n[" + ContractInstructions.at("/guardrails/user_turn_reminder") + "]"));
    }

    @Test
    void noReminderWithoutInstructionsOrWithoutAUserTurn() {
        List<LlmChatMessage> onlyAssistant = List.of(new LlmChatMessage("assistant", "a1"));
        List<LlmChatMessage> user = List.of(new LlmChatMessage("user", "q1"));

        assertThat(assembler.withTurnReminder(onlyAssistant, Set.of())).isEqualTo(onlyAssistant);
        assertThat(EngineFixtures.promptAssembler(null).withTurnReminder(user, Set.of())).isEqualTo(user);
    }

    // ── golden plumbing ─────────────────────────────────────────────────────

    private static void assertGolden(String name, String actual) {
        String resource = "/contract/prompt/" + name + ".txt";
        String expected;
        try (InputStream in = SystemPromptGoldenTest.class.getResourceAsStream(resource)) {
            expected = in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        if (expected == null || !expected.equals(actual)) {
            try {
                Path out = Path.of("build", "contract-golden", name + ".txt");
                Files.createDirectories(out.getParent());
                Files.writeString(out, actual, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // best effort; the assertion below still reports the difference
            }
        }
        assertThat(expected).as("golden %s (actual written to build/contract-golden/)", resource).isNotNull();
        assertThat(actual).as("golden %s", resource).isEqualTo(expected);
    }
}
