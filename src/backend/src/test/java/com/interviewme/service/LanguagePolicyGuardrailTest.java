package com.interviewme.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.model.JobPosting;
import com.interviewme.model.Profile;
import com.interviewme.repository.JobExperienceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * Spec 061 — the assistant converses only in Portuguese, English or Spanish; any other language
 * gets one fixed English refusal. Pins the JSON contract, the LAST position of the block in the
 * system prompt, the sandwich reminder and the languagePolicy test-mode key.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LanguagePolicyGuardrailTest {

    @Mock private JobExperienceRepository jobExperienceRepository;
    @InjectMocks private ChatService service;

    private JsonNode json;

    @BeforeEach
    void setUp() throws Exception {
        json = instructions();
        ReflectionTestUtils.setField(service, "ragInstructions", json);
        when(jobExperienceRepository.findByProfileIdAndVisibilityAndDeletedAtIsNull(anyLong(), any()))
            .thenReturn(List.of());
    }

    @Test
    void jsonRefusalIsTheJavaFallbackAndNamesTheThreeLanguages() {
        String refusal = json.at("/guardrails/language_policy/unsupported_language_response").asText();
        assertThat(refusal).isEqualTo(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(refusal).contains("English").contains("português").contains("español");
        assertThat(service.unsupportedLanguageResponse()).isEqualTo(refusal);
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
        String prompt = service.buildSystemPrompt(profile(), "CTX", Set.of());
        int policy = prompt.indexOf("LANGUAGE POLICY (decide this before every other rule):");
        assertThat(policy).isPositive();
        assertThat(policy).isGreaterThan(prompt.indexOf("CONVERSATION INTEGRITY:"));
        assertThat(policy).isGreaterThan(prompt.indexOf("CONTEXT (use ALL"));
        assertThat(prompt.substring(policy)).contains("\"" + ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE + "\"");
        assertThat(prompt).doesNotContain(ChatLanguagePolicy.PLACEHOLDER);
        assertThat(prompt).contains("- Language rule: ").contains("Spanish: respond entirely in Spanish");
    }

    @Test
    void testModeKeyDropsTheBlockAndItsReminder() {
        String prompt = service.buildSystemPrompt(profile(), "CTX", Set.of("languagePolicy"));
        assertThat(prompt).doesNotContain("LANGUAGE POLICY");
        // the early INSTRUCTIONS language rule (key "instructions") still restricts the languages
        assertThat(prompt).contains("Spanish: respond entirely in Spanish")
            .contains(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(service.userTurnReminder(Set.of("languagePolicy")))
            .isEqualTo(json.at("/guardrails/user_turn_reminder").asText());
    }

    @Test
    void reminderCarriesScopeThenLanguage() {
        String r = service.userTurnReminder(Set.of());
        String scope = json.at("/guardrails/user_turn_reminder").asText();
        assertThat(r).startsWith(scope + " LANGUAGE POLICY");
        assertThat(r).endsWith("\"" + ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE + "\"");
        assertThat(r).doesNotContain(ChatLanguagePolicy.PLACEHOLDER);
        // scope rails off: the language reminder stays on its own
        assertThat(service.userTurnReminder(Set.of("scope"))).startsWith("LANGUAGE POLICY");
        assertThat(service.userTurnReminder(Set.of("scope", "languagePolicy"))).isEmpty();
    }

    @Test
    void withoutJsonTheFallbackRulesStillRestrictTheLanguages() {
        ReflectionTestUtils.setField(service, "ragInstructions", null);
        String prompt = service.buildSystemPrompt(profile(), "CTX", Set.of());
        assertThat(prompt).contains("Portuguese, English or Spanish")
            .contains(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
        assertThat(service.userTurnReminder(Set.of())).isEmpty();
        assertThat(service.unsupportedLanguageResponse()).isEqualTo(ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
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

    private static Profile profile() {
        Profile p = new Profile();
        p.setId(10L);
        p.setFullName("Jane Doe");
        p.setHeadline("Backend engineer");
        return p;
    }

    /** Same loader as ConversationIntegrityGuardrailTest — the JSON lives in the sboot module. */
    private static JsonNode instructions() throws Exception {
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        return new ObjectMapper().readTree(Files.readString(path));
    }
}
