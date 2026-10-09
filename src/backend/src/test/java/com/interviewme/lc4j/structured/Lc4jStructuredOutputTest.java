package com.interviewme.lc4j.structured;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.job.AiJobDescriptionRequest;
import com.interviewme.graph.GraphSkillSyncService;
import com.interviewme.graph.SkillExtractionService;
import com.interviewme.model.Skill;
import com.interviewme.repository.LinkedInDraftRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.service.SalaryPrompts;
import com.interviewme.salary.service.SalarySuggestionService;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import com.interviewme.service.AiPromptResolverService;
import com.interviewme.service.JobPostingAiService;
import com.interviewme.service.LocaleResolverService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-065 — per caller, the LangChain4j structured path (AiServices record + the
 * {@link StructuredCalls} fallback) yields what main's own parser yields for the same raw reply
 * (fenced, prose-wrapped, garbage), and the prompts / attribution AiServices sends match main.
 * Synthetic data only.
 */
class Lc4jStructuredOutputTest {

    @AfterEach
    void clearThreadLocals() {
        FakeLlmHolder.clear();
        TenantContext.clear();
    }

    // ── salary ──────────────────────────────────────────────────────────────

    @Nested
    class Salary {
        static final String JSON = "{\"currency\":\"usd\",\"min\":5000,\"max\":8000,\"reasoning\":\"synthetic\"}";

        private final SalarySuggestionService service = new SalarySuggestionService(mock(LlmRouterService.class),
                mock(ByokAwareLlmRouter.class), Caffeine.newBuilder().build(), new IsoCurrency(),
                new SalaryBoundsValidator(Map.of("default", 50_000)));

        @ParameterizedTest
        @ValueSource(strings = {
                JSON,
                "```json\n" + JSON + "\n```",
                "Here is the estimate: " + JSON + " Hope it helps.",
                "{\"min\":5000,\"max\":8000}",
                "{\"currency\":\"BRL\",\"max\":8000}",
                "I cannot estimate that.",
                "{\"currency\": \"BRL\", \"min\": ",
        })
        void sameAsMainsParser(String raw) {
            SalarySuggestion viaLc4j = viaAssistant(ScriptedChatModel.replying(raw));
            SalarySuggestion viaMain = service.parseLlmJson(raw);

            if (viaMain == null) {
                assertThat(viaLc4j).isNull();
            } else {
                assertThat(viaLc4j).usingRecursiveComparison().ignoringFields("generatedAt").isEqualTo(viaMain);
            }
        }

        @Test
        void recordReturnType_appendsFormatInstructions_withoutResponseFormat() {
            ScriptedChatModel model = ScriptedChatModel.replying(JSON);

            viaAssistant(model);

            ChatRequest sent = model.lastRequest();
            assertThat(sent.responseFormat()).isNull();
            assertThat(((SystemMessage) sent.messages().get(0)).text()).isEqualTo(SalaryPrompts.SYSTEM_PROMPT);
            String user = ((UserMessage) sent.messages().get(1)).singleText();
            assertThat(user).startsWith("Role family: Backend");
            assertThat(user).contains("You must answer strictly in the following JSON format");
            assertThat(user).contains("\"currency\": (ISO 4217 currency code");
        }

        @Test
        void fakeHarness_okAndGarbage_areUnparseable_asOnMain() {
            assertThat(viaAssistant(new FakeChatModel(List.of()))).isNull();
            FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);
            assertThat(viaAssistant(new FakeChatModel(List.of()))).isNull();
            assertThat(service.parseLlmJson(FakeChatModel.GARBAGE_CONTENT)).isNull();
        }

        @Test
        void platformCall_isAttributedToSalarySuggestion() {
            CapturingModel model = new CapturingModel(JSON);
            LlmRouterService router = mock(LlmRouterService.class);
            when(router.chatModel(null, null)).thenReturn(model);
            ByokAwareLlmRouter byok = mock(ByokAwareLlmRouter.class);
            when(byok.userHasByok(anyLong(), anyLong())).thenReturn(false);
            SalarySuggestionService svc = new SalarySuggestionService(router, byok, Caffeine.newBuilder().build(),
                    new IsoCurrency(), new SalaryBoundsValidator(Map.of("BR", 200_000, "default", 50_000)));

            SalarySuggestion s = svc.suggest(7L, 21L, new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null));

            assertThat(s.source()).isEqualTo(SalarySuggestion.Source.LLM);
            assertThat(s.currency()).isEqualTo("USD");
            assertContext(model.contexts.get(0), 7L, 21L, "SALARY_SUGGESTION");
        }

        private SalarySuggestion viaAssistant(ChatModel model) {
            SalaryAssistant assistant = StructuredCalls.assistant(SalaryAssistant.class, model);
            String user = SalaryPrompts.userTemplate(new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null));
            return StructuredCalls.parseOrFallback(
                    () -> SalarySuggestionService.fromEstimate(assistant.suggest(SalaryPrompts.SYSTEM_PROMPT, user)),
                    service::parseLlmJson);
        }
    }

    // ── LinkedIn inbox draft ───────────────────────────────────────────────

    @Nested
    class LinkedInDraft {

        @ParameterizedTest
        @ValueSource(strings = {
                "{\"category\":\"founder\",\"suggestedReply\":\"Happy to chat.\"}",
                "```json\n{\"category\":\"SPAM\",\"suggestedReply\":\"No, thanks.\"}\n```",
                "{\"category\":\"PARTNER\",\"suggestedReply\":\"Hello.\"}",
                "{\"suggestedReply\":\"Category missing.\"}",
                "{\"category\":\"RECRUITER\"}",
                "Thanks for reaching out, tell me more.",
        })
        void sameAsMainsParser(String raw) {
            var service = draftService(ScriptedChatModel.replying(raw));
            var viaLc4j = createDraft(service);
            var viaMain = mainDraftParse(raw);

            assertThat(viaLc4j.category()).isEqualTo(viaMain[0]);
            assertThat(viaLc4j.suggestedReply()).isEqualTo(viaMain[1]);
        }

        @Test
        void legacyQuirks_fixedSystemPrompt_unspecifiedKind_tenantFromContextAtCallTime() {
            CapturingModel model = new CapturingModel("{\"category\":\"RECRUITER\",\"suggestedReply\":\"Sure.\"}");
            var service = draftService(model);

            createDraft(service);

            assertContext(model.contexts.get(0), 1L, null, LlmCallContext.DEFAULT_REQUEST_KIND);
            ChatRequest sent = model.requests.get(0);
            assertThat(((SystemMessage) sent.messages().get(0)).text()).isEqualTo("You are a helpful AI assistant.");
            assertThat(((UserMessage) sent.messages().get(1)).singleText())
                    .contains("Hi from {{acme-widgets}}") // braces in user text are sent verbatim
                    .contains("You must answer strictly in the following JSON format");
        }

        private com.interviewme.service.LinkedInDraftService draftService(ChatModel model) {
            LlmRouterService router = mock(LlmRouterService.class);
            when(router.chatModel(nullable(String.class), nullable(String.class))).thenReturn(model);
            LinkedInDraftRepository drafts = mock(LinkedInDraftRepository.class);
            when(drafts.save(any())).thenAnswer(inv -> inv.getArgument(0));
            ProfileRepository profiles = mock(ProfileRepository.class);
            com.interviewme.model.Profile profile = new com.interviewme.model.Profile();
            profile.setId(11L);
            profile.setTenantId(1L);
            when(profiles.findByIdAndTenantId(11L, 1L)).thenReturn(Optional.of(profile));
            FreeTierService freeTier = mock(FreeTierService.class);
            when(freeTier.tryConsumeFreeTier(anyLong(), any())).thenReturn(true);
            return new com.interviewme.service.LinkedInDraftService(drafts, profiles,
                    LinkedInAssistantConfig.create(router), freeTier, mock(CoinWalletService.class), new ObjectMapper());
        }

        private com.interviewme.dto.linkedin.DraftResponse createDraft(com.interviewme.service.LinkedInDraftService service) {
            TenantContext.setTenantId(1L);
            return service.createDraft(11L, new com.interviewme.dto.linkedin.CreateDraftRequest(
                    "Hi from {{acme-widgets}}, Candidate Alpha. Interested?", "professional"));
        }

        /** Main's inline parse (LinkedInDraftService on main), for comparison. */
        private String[] mainDraftParse(String raw) {
            String category = "OTHER";
            String reply = raw;
            try {
                String cleaned = raw.trim();
                if (cleaned.startsWith("```json")) cleaned = cleaned.substring(7);
                else if (cleaned.startsWith("```")) cleaned = cleaned.substring(3);
                if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
                var root = new ObjectMapper().readTree(cleaned.trim());
                String c = root.path("category").asText("OTHER");
                try {
                    category = com.interviewme.model.DraftCategory.valueOf(c.toUpperCase()).name();
                } catch (IllegalArgumentException e) {
                    category = "OTHER";
                }
                reply = root.path("suggestedReply").asText(raw);
            } catch (Exception ignored) {
                // raw text kept
            }
            return new String[] {category, reply};
        }
    }

    // ── skill extraction / job posting: raw-reply assistants ────────────────

    @Test
    void skillExtraction_isAttributedToSkillExtraction_andKeepsMainsSystemPrompt() {
        CapturingModel model = new CapturingModel("```json\n[{\"name\":\"Java\",\"category\":\"Programming Languages\"}]\n```");
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel(null, null)).thenReturn(model);
        SkillRepository skills = mock(SkillRepository.class);
        when(skills.findByNameIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(skills.save(any(Skill.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = new SkillExtractionService(router, skills, mock(GraphSkillSyncService.class))
                .extractAndSync(3L, "Candidate Beta writes Java.");

        assertThat(result).extracting("name").containsExactly("Java");
        assertContext(model.contexts.get(0), 3L, null, "SKILL_EXTRACTION");
        assertThat(((SystemMessage) model.requests.get(0).messages().get(0)).text())
                .startsWith("You are a skill extraction assistant.")
                .contains("[{\"name\":\"Java\",\"category\":\"Programming Languages\"}");
        assertThat(((UserMessage) model.requests.get(0).messages().get(1)).singleText())
                .isEqualTo("Candidate Beta writes Java."); // String return: no format instructions
    }

    @Test
    void jobPosting_sendsTheTenantPromptVerbatim_includingItsLiteralPlaceholders() {
        CapturingModel model = new CapturingModel("[DESCRIPTION]\nSynthetic.\n[/DESCRIPTION]");
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel(null, null)).thenReturn(model);
        AiPromptResolverService prompts = mock(AiPromptResolverService.class);
        when(prompts.resolve(anyLong(), any())).thenReturn("Write in {{locale}} for {{companyName}}.");
        LocaleResolverService locales = mock(LocaleResolverService.class);
        when(locales.resolve(anyLong(), nullable(Long.class))).thenReturn("en");

        var r = new JobPostingAiService(router, mock(ByokAwareLlmRouter.class), prompts, locales)
                .generateJobDescription(5L, null, new AiJobDescriptionRequest("Backend Engineer", null, null, null, null,
                        "Seed with {{braces}}", null, null, null, null, null, null, null, "en"));

        assertThat(r.description()).isEqualTo("Synthetic.");
        assertContext(model.contexts.get(0), 5L, null, "JOB_POSTING_AI");
        assertThat(((SystemMessage) model.requests.get(0).messages().get(0)).text())
                .isEqualTo("Write in {{locale}} for {{companyName}}.");
        assertThat(((UserMessage) model.requests.get(0).messages().get(1)).singleText()).contains("Seed with {{braces}}");
    }

    @Test
    void jobPosting_byokUser_usesTheModelFromChatModelForUser() {
        ScriptedChatModel inner = ScriptedChatModel.replying("plain description");
        ByokAwareLlmRouter byok = mock(ByokAwareLlmRouter.class);
        when(byok.chatModelForUser(5L, 9L, "JOB_POSTING_AI")).thenReturn(new FacadeChatModel(LlmSource.BYOK_USER,
                (system, history) -> new com.interviewme.aichat.client.LlmCompletionResult(
                        new com.interviewme.aichat.client.LlmRequest(system, history, 800, 0.3),
                        new com.interviewme.aichat.client.LlmResponse("plain description", 1, 1, 2, "openai", "m", 1L),
                        LlmSource.BYOK_USER)));
        AiPromptResolverService prompts = mock(AiPromptResolverService.class);
        when(prompts.resolve(anyLong(), any())).thenReturn("System.");

        var r = new JobPostingAiService(mock(LlmRouterService.class), byok, prompts, mock(LocaleResolverService.class))
                .generateJobDescription(5L, 9L, new AiJobDescriptionRequest("Backend Engineer", null, null, null, null,
                        null, null, null, null, null, null, null, null, "en"));

        assertThat(r.description()).isEqualTo("plain description");
        assertThat(inner.requests()).isEmpty();
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private static void assertContext(Snapshot ctx, Long tenantId, Long userId, String kind) {
        assertThat(ctx).isNotNull();
        assertThat(ctx.tenantId()).isEqualTo(tenantId);
        assertThat(ctx.userId()).isEqualTo(userId);
        assertThat(ctx.requestKind()).isEqualTo(kind);
        assertThat(ctx.source()).isEqualTo(LlmSource.PLATFORM_PROXY);
    }

    record Snapshot(Long tenantId, Long userId, String requestKind, LlmSource source) {
    }

    /** Answers a fixed reply and records the request plus the attribution scope it ran under. */
    static final class CapturingModel implements ChatModel {
        final String reply;
        final List<ChatRequest> requests = new ArrayList<>();
        final List<Snapshot> contexts = new ArrayList<>();

        CapturingModel(String reply) {
            this.reply = reply;
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            requests.add(request);
            LlmCallContext c = LlmCallContext.current();
            contexts.add(c == null ? null : new Snapshot(c.tenantId(), c.userId(), c.requestKind(), c.source()));
            return ChatResponse.builder().aiMessage(AiMessage.from(reply)).build();
        }
    }
}
