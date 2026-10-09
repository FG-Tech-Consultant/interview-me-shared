package com.interviewme.lc4j.structured;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.exception.ByokBudgetExceededException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.byok.service.DecryptedByokConfig;
import com.interviewme.byok.service.UserLlmConfigService;
import dev.langchain4j.service.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-064 — {@code ByokAwareLlmRouter.chatModelForUser(..)}: the same BYOK / platform
 * decision, cap, tenant check and test-result recording as {@code completeForUser}, handed out
 * as a LangChain4j model that AiServices assistants call. Synthetic data only.
 */
class ByokAwareChatModelForUserTest {

    private static final long TENANT = 1L;
    private static final long USER = 21L;
    private static final String KIND = "LINKEDIN_POST_DRAFT";

    private LlmRouterService llmRouter;
    private UserLlmConfigService configService;
    private UsageQueryService usage;
    private ByokAwareLlmRouter router;

    @BeforeEach
    void setUp() {
        llmRouter = mock(LlmRouterService.class);
        configService = mock(UserLlmConfigService.class);
        usage = mock(UsageQueryService.class);
        router = new ByokAwareLlmRouter(llmRouter, configService, usage);
        when(usage.getMonthlyCap()).thenReturn(1_000L);
    }

    @Test
    void noByok_isThePlatformPath_withMainsAttributionAndTrackedTokens() {
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.empty());
        when(llmRouter.completeWithRequestAudited(eq(TENANT), eq(USER), eq(KIND), isNull(), isNull(), anyString(), any()))
                .thenReturn(result("Synthetic post for acme-widgets.", LlmSource.PLATFORM_PROXY));

        FacadeChatModel model = router.chatModelForUser(TENANT, USER, KIND);
        Result<String> reply = StructuredCalls.assistant(LinkedInPostAssistant.class, model)
                .draft("You write LinkedIn posts.", "Generate a post.");

        assertThat(model.source()).isEqualTo(LlmSource.PLATFORM_PROXY);
        assertThat(reply.content()).isEqualTo("Synthetic post for acme-widgets.");
        assertThat(reply.tokenUsage().inputTokenCount()).isEqualTo(70);
        assertThat(reply.tokenUsage().outputTokenCount()).isEqualTo(30);
        assertThat(reply.tokenUsage().totalTokenCount()).isEqualTo(100);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmChatMessage>> history = ArgumentCaptor.forClass(List.class);
        verify(llmRouter).completeWithRequestAudited(eq(TENANT), eq(USER), eq(KIND), isNull(), isNull(),
                eq("You write LinkedIn posts."), history.capture());
        assertThat(history.getValue()).containsExactly(new LlmChatMessage("user", "Generate a post."));
        verify(llmRouter, never()).completeWithByokModel(any(), any(), any(), any(), any(), any());
    }

    @Test
    void anonymousCaller_isThePlatformPath_withoutAConfigLookup() {
        FacadeChatModel model = router.chatModelForUser(TENANT, null, KIND);

        assertThat(model.source()).isEqualTo(LlmSource.PLATFORM_PROXY);
        verify(configService, never()).resolveForCall(any(), any());
    }

    @Test
    void byok_callsTheUsersModel_andRecordsSuccess() {
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.of(byokConfig()));
        when(usage.getMonthlyTokensForUser(USER)).thenReturn(10L);
        when(llmRouter.completeWithByokModel(eq(TENANT), eq(USER), eq(KIND), any(ByokModelSpec.class), anyString(), any()))
                .thenReturn(result("BYOK post.", LlmSource.BYOK_USER));

        FacadeChatModel model = router.chatModelForUser(TENANT, USER, KIND);
        Result<String> reply = StructuredCalls.assistant(LinkedInPostAssistant.class, model).draft("System.", "Prompt.");

        assertThat(model.source()).isEqualTo(LlmSource.BYOK_USER);
        assertThat(reply.content()).isEqualTo("BYOK post.");
        ArgumentCaptor<ByokModelSpec> spec = ArgumentCaptor.forClass(ByokModelSpec.class);
        verify(llmRouter).completeWithByokModel(eq(TENANT), eq(USER), eq(KIND), spec.capture(), eq("System."), any());
        assertThat(spec.getValue().provider()).isEqualTo("openai");
        assertThat(spec.getValue().model()).isEqualTo("synthetic-model");
        verify(configService).recordTestResult(USER, true, null);
    }

    @Test
    void byok_failure_recordsTheMappedCodeAndRethrows() {
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.of(byokConfig()));
        when(usage.getMonthlyTokensForUser(USER)).thenReturn(10L);
        when(llmRouter.completeWithByokModel(anyLong(), anyLong(), anyString(), any(), any(), any()))
                .thenThrow(new RuntimeException("provider down"));

        FacadeChatModel model = router.chatModelForUser(TENANT, USER, KIND);

        assertThatThrownBy(() -> StructuredCalls.assistant(LinkedInPostAssistant.class, model).draft("System.", "Prompt."))
                .hasMessageContaining("provider down");
        verify(configService).recordTestResult(USER, false, "PROVIDER_UNREACHABLE");
    }

    @Test
    void byok_overTheMonthlyCap_throwsAtResolution_withoutContactingAnyProvider() {
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.of(byokConfig()));
        when(usage.getMonthlyTokensForUser(USER)).thenReturn(1_000L);

        assertThatThrownBy(() -> router.chatModelForUser(TENANT, USER, KIND))
                .isInstanceOf(ByokBudgetExceededException.class);
        verify(llmRouter, never()).completeWithByokModel(any(), any(), any(), any(), any(), any());
        verify(configService, never()).recordTestResult(any(), anyBoolean(), any());
    }

    private static DecryptedByokConfig byokConfig() {
        return new DecryptedByokConfig("openai", "synthetic-model", null, "sk-synthetic-key");
    }

    private static LlmCompletionResult result(String content, LlmSource source) {
        return new LlmCompletionResult(new LlmRequest("system", List.of(), 800, 0.3),
                new LlmResponse(content, 70, 30, 100, "synthetic", "synthetic-model", 5L), source);
    }
}
