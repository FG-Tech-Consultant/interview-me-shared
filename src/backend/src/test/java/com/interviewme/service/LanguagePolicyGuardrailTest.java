package com.interviewme.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.model.JobPosting;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfilePromptFacts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 061 — the assistant converses only in Portuguese, English or Spanish; any other language
 * gets one fixed English refusal. Pins the JSON contract, the LAST position of the block in the
 * system prompt, the sandwich reminder and the languagePolicy test-mode key.
 *
 * <p>Spec 053 — on this branch the profile-chat prompt and the turn reminder are built by
 * {@link ProfileChatPromptAssembler} (main: {@code ChatService.buildSystemPrompt} /
 * {@code userTurnReminder}); same assertions, same inputs.
 */
class LanguagePolicyGuardrailTest {

    private JsonNode json;
    private ProfileChatPromptAssembler assembler;

    @BeforeEach
    void setUp() throws Exception {
        String raw = Files.readString(instructionsPath());
        json = new ObjectMapper().readTree(raw);
        assembler = ProfileChatPromptAssembler.fromJson(raw);
    }

    @Test
    void jsonRefusalIsTheJavaFallbackAndNamesTheThreeLanguages() {
        String refusal = json.at("/guardrails/language_policy/unsupported_language_response").asText();
        assertThat(refusal).isEqualTo(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(refusal).contains("English").contains("português").contains("español");
        assertThat(assembler.unsupportedLanguageResponse()).isEqualTo(refusal);
    }

    @Test
    void rulesCoverSpanishTheRefusalAndMixedLanguageMessages() {
        JsonNode rules = json.at("/guardrails/language_policy/rules");
        assertThat(rules.isArray()).isTrue();
        assertThat(rules.size()).isEqualTo(5);
        StringBuilder sb = new StringBuilder();
        rules.forEach(r -> sb.append(r.asText()).append(' '));
        assertThat(sb.toString())
            .contains("only in Portuguese, English or Spanish")
            .contains("answer entirely in Spanish")
            .contains(ChatLanguagePolicy.PLACEHOLDER)
            .contains("do not change its language");
        assertThat(json.at("/instructions/language/rule").asText()).contains("Spanish")
            .doesNotContain("For any other language, respond in English");
        assertThat(json.at("/instructions/language/examples/spanish_input").asText()).isEqualTo("Respond in Spanish");
    }

    @Test
    void blockIsRenderedLastWithTheRefusalFilledIn() {
        String prompt = assembler.systemPrompt(facts(), "CTX", Set.of(), null);
        int policy = prompt.indexOf("LANGUAGE POLICY (decide this before every other rule):");
        assertThat(policy).isPositive();
        assertThat(policy).isGreaterThan(prompt.indexOf("CONVERSATION INTEGRITY:"));
        assertThat(policy).isGreaterThan(prompt.indexOf("CONTEXT (use ALL"));
        assertThat(prompt.substring(policy)).contains("\"" + ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE + "\"");
        assertThat(prompt).doesNotContain(ChatLanguagePolicy.PLACEHOLDER);
        assertThat(prompt).contains("- Language rule: ").contains("Spanish: respond entirely in Spanish");
    }

    @Test
    void experimentalBlockStillGoesAfterThePolicy() {
        String prompt = assembler.systemPrompt(facts(), "CTX", Set.of(), "rule X");
        assertThat(prompt.indexOf("EXPERIMENTAL GUARDRAIL (evaluation):"))
            .isGreaterThan(prompt.indexOf("LANGUAGE POLICY (decide this before every other rule):"));
        assertThat(prompt).endsWith("\nEXPERIMENTAL GUARDRAIL (evaluation):\nrule X\n");
    }

    @Test
    void testModeKeyDropsTheBlockAndItsReminder() {
        String prompt = assembler.systemPrompt(facts(), "CTX", Set.of("languagePolicy"), null);
        assertThat(prompt).doesNotContain("LANGUAGE POLICY");
        // the early INSTRUCTIONS language rule (key "instructions") still restricts the languages
        assertThat(prompt).contains("Spanish: respond entirely in Spanish")
            .contains(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(assembler.turnReminder(Set.of("languagePolicy")))
            .isEqualTo(json.at("/guardrails/user_turn_reminder").asText());
    }

    @Test
    void reminderCarriesScopeThenLanguage() {
        String r = assembler.turnReminder(Set.of());
        String scope = json.at("/guardrails/user_turn_reminder").asText();
        assertThat(r).startsWith(scope + " LANGUAGE POLICY");
        assertThat(r).endsWith("\"" + ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE + "\"");
        assertThat(r).doesNotContain(ChatLanguagePolicy.PLACEHOLDER);
        // scope rails off: the language reminder stays on its own
        assertThat(assembler.turnReminder(Set.of("scope"))).startsWith("LANGUAGE POLICY");
        assertThat(assembler.turnReminder(Set.of("scope", "languagePolicy"))).isNull();
        // and it is exactly what goes after the last user message
        assertThat(assembler.withTurnReminder(List.of(new LlmChatMessage("user", "q")), Set.of()))
            .containsExactly(new LlmChatMessage("user", "q\n\n[" + r + "]"));
    }

    @Test
    void withoutJsonTheFallbackRulesStillRestrictTheLanguages() {
        ProfileChatPromptAssembler bare = ProfileChatPromptAssembler.fromJson(null);
        String prompt = bare.systemPrompt(facts(), "CTX", Set.of(), null);
        assertThat(prompt).contains("Portuguese, English or Spanish")
            .contains(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(bare.turnReminder(Set.of())).isNull();
        assertThat(bare.unsupportedLanguageResponse()).isEqualTo(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
    }

    @Test
    void jobChatRuleCarriesTheSameRefusal() {
        assertThat(ChatLanguagePolicy.JOB_CHAT_RULE)
            .contains("only in Portuguese, English or Spanish")
            .contains("\"" + ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE + "\"");
    }

    @Test
    void jobFitPromptEndsWithThePolicyOnlyInConversationalMode() {
        JobFitChatService jobFit = new JobFitChatService(null, null, null, null, null, null, null, null);
        JobPosting job = new JobPosting();
        job.setTitle("Senior Java Engineer");
        job.setDescription("Payments platform");
        String chat = jobFit.buildJobFitSystemPrompt(job, "es", false);
        assertThat(chat.strip()).endsWith(ChatLanguagePolicy.JOB_CHAT_RULE);
        assertThat(chat).contains("must be written in Spanish");
        String immediate = jobFit.buildJobFitSystemPrompt(job, "es", true);
        assertThat(immediate).doesNotContain("LANGUAGE POLICY");
    }

    private static ProfilePromptFacts facts() {
        return new ProfilePromptFacts("Jane Doe", "Backend engineer", null, null, null);
    }

    /** Same location as ConversationIntegrityGuardrailTest — the JSON lives in the sboot module. */
    private static Path instructionsPath() {
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        return path;
    }
}
