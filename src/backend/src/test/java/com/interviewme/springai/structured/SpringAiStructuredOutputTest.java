package com.interviewme.springai.structured;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.structured.LenientOutputConverter;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.dto.job.AiJobDescriptionResponse;
import com.interviewme.graph.GraphSkillSyncService;
import com.interviewme.graph.SkillExtractionService;
import com.interviewme.graph.SkillExtractionService.ExtractedSkillEntry;
import com.interviewme.linkedin.dto.LinkedInLlmResult;
import com.interviewme.repository.LinkedInDraftRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.service.SalarySuggestionService;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import com.interviewme.service.AiPromptResolverService;
import com.interviewme.service.JobPostingAiService;
import com.interviewme.service.LinkedInDraftService;
import com.interviewme.service.LinkedInPromptService;
import com.interviewme.service.LocaleResolverService;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-065 — per caller, the Spring AI structured-output path
 * ({@code ChatClient...entity(converter)}) yields exactly what main's parser yields for the
 * same raw reply: fenced, prose-wrapped, garbage and the awkward edge shapes (nulls, wrong
 * types, numbers as strings). Well-formed replies must be handled by the framework binding
 * itself (not only by the fallback), or the port would be nominal.
 *
 * <p>All replies are synthetic.
 */
class SpringAiStructuredOutputTest {

    // ── salary ──────────────────────────────────────────────────────────────

    @Nested
    class Salary {
        final SalarySuggestionService service = new SalarySuggestionService(mock(LlmRouterService.class),
                mock(ByokAwareLlmRouter.class), Caffeine.newBuilder().build(), new IsoCurrency(),
                new SalaryBoundsValidator(Map.of("default", 50_000)), new SalaryChatCalls(new AiProperties()));
        final StructuredOutputConverter<SalarySuggestion> converter = SalaryChatCalls.converter(service::parseLlmJson);

        static final String JSON = "{\"currency\":\"brl\",\"min\":15000,\"max\":22000,\"reasoning\":\"synthetic\"}";

        @ParameterizedTest
        @ValueSource(strings = {
                JSON,
                "```json\n" + JSON + "\n```",
                "```\n" + JSON + "\n```",
                "Here you go: " + JSON + " Thanks.",
                "I cannot estimate that.",
                "{\"min\":15000,\"max\":22000}",
                "{\"currency\":null,\"min\":1,\"max\":2}",
                "{\"currency\":\"BRL\",\"min\":\"15000\",\"max\":22000.7}",
                "{\"currency\":\"BRL\",\"min\":null,\"reasoning\":null}",
                "{\"currency\":5,\"min\":1,\"max\":2}",
                "{\"currency\":\"BRL\",\"min\":1,\"max\":2,\"extra\":{\"a\":1}}",
                "[{\"currency\":\"BRL\",\"min\":1,\"max\":2}]",
                "{\"currency\":\"BRL\",",
                "",
                "   "
        })
        void sameAsMainParser(String raw) {
            assertSameSalary(converter.convert(raw), service.parseLlmJson(raw));
        }

        @Test
        void wellFormedReplyIsBoundByTheFramework() {
            SalarySuggestion typed = lenient(converter).tryPrimary("```json\n" + JSON + "\n```");
            assertThat(typed).isNotNull();
            assertThat(typed.currency()).isEqualTo("BRL");
            assertThat(typed.min()).isEqualTo(15000);
            assertThat(typed.source()).isEqualTo(SalarySuggestion.Source.LLM);
        }

        @Test
        void schemaInstructionsGoInThePrompt() {
            ScriptedChatModel model = ScriptedChatModel.replying(JSON);
            new SalaryChatCalls(new AiProperties()).suggest(model.client(), 1L, 2L, "sys", "Role family: Backend",
                    service::parseLlmJson);

            String sent = model.modelPrompts().get(0).getUserMessage().getText();
            assertThat(sent).startsWith("Role family: Backend").contains("JSON Schema").contains("\"currency\"");
            assertThat(model.calls().get(0).requestKind()).isEqualTo("SALARY_SUGGESTION");
        }

        private void assertSameSalary(SalarySuggestion actual, SalarySuggestion expected) {
            if (expected == null) {
                assertThat(actual).isNull();
                return;
            }
            assertThat(actual).isNotNull();
            assertThat(actual.withFromCache(false)).usingRecursiveComparison().ignoringFields("generatedAt")
                    .isEqualTo(expected.withFromCache(false));
        }
    }

    // ── job posting (tagged text) ───────────────────────────────────────────

    @Nested
    class JobPosting {
        final JobPostingAiService service = new JobPostingAiService(mock(LlmRouterService.class),
                mock(ByokAwareLlmRouter.class), mock(AiPromptResolverService.class), mock(LocaleResolverService.class),
                new JobPostingChatCalls(new AiProperties()));

        @ParameterizedTest
        @ValueSource(strings = {
                "[DESCRIPTION]\nacme-widgets is hiring.\n[/DESCRIPTION]\n[SUGGESTED_SKILLS:Java, Kafka]",
                "Sure!\n[DESCRIPTION]x[/DESCRIPTION]\n[REQUIREMENTS]- Java[/REQUIREMENTS]\nBye.",
                "A plain description without tags.",
                "{\"description\":\"json is not the format\"}"
        })
        void sameAsMainParserAndPromptUntouched(String raw) {
            ScriptedChatModel model = ScriptedChatModel.replying(raw);
            AiJobDescriptionResponse r = new JobPostingChatCalls(new AiProperties())
                    .generate(model.client(), 1L, null, "Use the tags.", "Create a job posting for: Backend",
                            service::parseResponse);

            assertThat(r).isEqualTo(service.parseResponse(raw));
            assertThat(model.modelPrompts().get(0).getUserMessage().getText())
                    .isEqualTo("Create a job posting for: Backend");
            assertThat(model.calls().get(0).requestKind()).isEqualTo("JOB_POSTING_AI");
        }
    }

    // ── skill extraction (list type) ────────────────────────────────────────

    @Nested
    class Skills {
        final SkillExtractionService service = new SkillExtractionService(mock(LlmRouterService.class),
                mock(SkillRepository.class), mock(GraphSkillSyncService.class),
                new SkillExtractionChatCalls(mock(LlmRouterService.class), new AiProperties()));
        final StructuredOutputConverter<List<ExtractedSkillEntry>> converter =
                SkillExtractionChatCalls.converter(service::parseEntries);

        static final String ARRAY = "[{\"name\":\"Java\",\"category\":\"Programming Languages\"},"
                + "{\"name\":\" Kafka \",\"category\":\"Data & AI\"},{\"name\":\"Teamwork\"},{\"name\":\"  \"}]";

        @ParameterizedTest
        @ValueSource(strings = {
                ARRAY,
                "```json\n" + ARRAY + "\n```",
                "Here are the skills: " + ARRAY + " Done.",
                "No skills found.",
                "[{\"name\": Java}]",
                "[]",
                "[null, {\"name\":\"Java\"}]",
                "[{\"name\":5,\"category\":\"Other\"}]",
                "[{\"name\":\"Go\",\"category\":null}]",
                "[\"Java\", \"Go\"]"
        })
        void sameAsMainParser(String raw) {
            assertThat(normalise(converter.convert(raw))).isEqualTo(normalise(service.parseEntries(raw)));
        }

        @Test
        void wellFormedReplyIsBoundByTheFramework() {
            assertThat(lenient(converter).tryPrimary(ARRAY))
                    .extracting(ExtractedSkillEntry::name)
                    .containsExactly("Java", " Kafka ", "Teamwork");
        }

        @Test
        void callUsesThePlatformClientAndSkillExtractionKind() {
            ScriptedChatModel model = ScriptedChatModel.replying(ARRAY);
            LlmRouterService router = mock(LlmRouterService.class);
            when(router.chatClient(isNull(), isNull())).thenAnswer(inv -> model.client());

            List<ExtractedSkillEntry> out = new SkillExtractionChatCalls(router, new AiProperties())
                    .extract(3L, "Extract skills.", "Candidate Alpha writes Java.", service::parseEntries);

            assertThat(out).hasSize(3);
            assertThat(model.calls().get(0).requestKind()).isEqualTo("SKILL_EXTRACTION");
            assertThat(model.calls().get(0).tenantId()).isEqualTo(3L);
            assertThat(model.modelPrompts().get(0).getUserMessage().getText()).contains("JSON Schema");
        }

        /** Main keeps an explicit null category; the service maps it to "Other" either way. */
        private List<ExtractedSkillEntry> normalise(List<ExtractedSkillEntry> entries) {
            return entries.stream()
                    .map(e -> new ExtractedSkillEntry(e.name(), e.category() != null ? e.category() : "Other"))
                    .toList();
        }
    }

    // ── LinkedIn profile score ──────────────────────────────────────────────

    @Nested
    class LinkedInScore {
        final LinkedInPromptService prompts = new LinkedInPromptService(mock(AiPromptResolverService.class));
        final StructuredOutputConverter<LinkedInLlmResult> converter =
                LinkedInChatCalls.scoreConverter(prompts::parseScoringResponse);

        static final String LEGACY = "{\"overallScore\": 140, \"sections\": ["
                + "{\"sectionName\":\"HEADLINE\",\"score\":80,\"explanation\":\"Clear.\",\"suggestion\":\"Add a metric.\"},"
                + "{\"sectionName\":\"ABOUT\",\"score\":-5}]}";
        static final String MODULE_30 = "{\"sections\": [{\"sectionName\":\"HEADLINE\",\"score\":70}],"
                + " \"scores\": {\"clarity\": 6, \"overall\": 72.6}}";

        @ParameterizedTest
        @ValueSource(strings = {
                LEGACY,
                "```json\n" + LEGACY + "\n```",
                MODULE_30,
                "{\"scores\": {\"overall\": null}, \"sections\": []}",
                "{\"overallScore\": null, \"scores\": {\"overall\": 80}}",
                "{\"overallScore\": \"90\"}",
                "{\"overallScore\": 61.9}",
                "{\"sections\": [null, {\"sectionName\": null, \"score\": null}]}",
                "{\"sections\": {\"not\": \"an array\"}}",
                "{\"sections\": [\"HEADLINE\"]}",
                "[1, 2]",
                "Here is the analysis: " + LEGACY,
                "Unable to analyse this profile."
        })
        void sameAsMainParser(String raw) {
            assertThat(converter.convert(raw)).isEqualTo(prompts.parseScoringResponse(raw));
        }

        @Test
        void bothFormatsAreBoundByTheFramework() {
            assertThat(lenient(converter).tryPrimary(LEGACY).overallScore()).isEqualTo(100);
            assertThat(lenient(converter).tryPrimary(MODULE_30).overallScore()).isEqualTo(72);
        }

        @Test
        void legacyQuirksAreKept() {
            ScriptedChatModel model = ScriptedChatModel.replying(LEGACY);
            LlmRouterService router = mock(LlmRouterService.class);
            when(router.chatClient(isNull(), isNull())).thenAnswer(inv -> model.client());
            com.interviewme.common.util.TenantContext.setTenantId(9L);
            try {
                new LinkedInChatCalls(router, new AiProperties()).score("Score this profile.",
                        prompts::parseScoringResponse);
            } finally {
                com.interviewme.common.util.TenantContext.clear();
            }

            ScriptedChatModel.Call call = model.calls().get(0);
            assertThat(call.systemText()).isEqualTo("You are a helpful AI assistant.");
            assertThat(call.requestKind()).isEqualTo("UNSPECIFIED");
            assertThat(call.tenantId()).isEqualTo(9L);
            assertThat(call.userId()).isNull();
            // The scorer template fixes its own format: nothing is appended.
            assertThat(model.modelPrompts().get(0).getUserMessage().getText()).isEqualTo("Score this profile.");
        }
    }

    // ── LinkedIn additional suggestions ─────────────────────────────────────

    @Nested
    class LinkedInSuggestions {
        final LinkedInPromptService prompts = new LinkedInPromptService(mock(AiPromptResolverService.class));
        final StructuredOutputConverter<List<String>> converter =
                LinkedInChatCalls.suggestionsConverter(prompts::parseAdditionalSuggestions);

        @ParameterizedTest
        @ValueSource(strings = {
                "{\"suggestions\": [\"Add a metric.\", \"Name the stack.\"]}",
                "```json\n{\"suggestions\": [\"One.\"]}\n```",
                "{\"suggestions\": \"not a list\"}",
                "{\"suggestions\": [null, \"x\"]}",
                "{\"suggestions\": [1, 2]}",
                "{}",
                "Sorry, no suggestions."
        })
        void sameAsMainParser(String raw) {
            assertThat(converter.convert(raw)).isEqualTo(prompts.parseAdditionalSuggestions(raw));
        }
    }

    // ── LinkedIn inbox draft ────────────────────────────────────────────────

    @Nested
    class LinkedInDraft {
        final LinkedInDraftService service = new LinkedInDraftService(mock(LinkedInDraftRepository.class),
                mock(ProfileRepository.class), mock(LinkedInChatCalls.class), mock(FreeTierService.class),
                mock(CoinWalletService.class), new ObjectMapper());
        final StructuredOutputConverter<LinkedInChatCalls.DraftReply> converter =
                LinkedInChatCalls.draftConverter(service::parseDraft);

        @ParameterizedTest
        @ValueSource(strings = {
                "{\"category\":\"recruiter\",\"suggestedReply\":\"Thanks, happy to talk.\"}",
                "```json\n{\"category\":\"FOUNDER\",\"suggestedReply\":\"Sounds good.\"}\n```",
                "{\"category\":\"PARTNER\",\"suggestedReply\":\"Hello.\"}",
                "{\"suggestedReply\":\"No category.\"}",
                "{\"category\":\"SPAM\"}",
                "{\"category\":null,\"suggestedReply\":null}",
                "{\"category\":3,\"suggestedReply\":\"x\"}",
                "\"just a json string\"",
                "Thanks for reaching out, I would love to hear more."
        })
        void sameAsMainParser(String raw) {
            assertThat(converter.convert(raw)).isEqualTo(service.parseDraft(raw));
        }

        @Test
        void wellFormedReplyIsBoundByTheFramework() {
            assertThat(lenient(converter).tryPrimary("{\"category\":\"recruiter\",\"suggestedReply\":\"Hi.\"}"))
                    .isEqualTo(new LinkedInChatCalls.DraftReply("recruiter", "Hi."));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> LenientOutputConverter<?, T> lenient(StructuredOutputConverter<T> converter) {
        return (LenientOutputConverter<?, T>) converter;
    }
}
