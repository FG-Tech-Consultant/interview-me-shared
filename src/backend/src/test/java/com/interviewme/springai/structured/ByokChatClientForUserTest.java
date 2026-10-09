package com.interviewme.springai.structured;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.ByokBudgetExceededException;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.aichat.springai.structured.StructuredCall;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.byok.service.DecryptedByokConfig;
import com.interviewme.byok.service.UserLlmConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-064 — {@code ByokAwareLlmRouter.chatClientForUser(..)} makes the same decisions
 * as {@code completeForUser(..)}: BYOK (cap enforced, tenant-checked config, test result
 * recorded) or the platform routed client. Synthetic data only.
 */
class ByokChatClientForUserTest {

    private static final long TENANT = 1L;
    private static final long USER = 21L;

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
        when(usage.getMonthlyCap()).thenReturn(1_000_000L);
        when(usage.getMonthlyTokensForUser(anyLong())).thenReturn(10L);
    }

    private void userHasByok() {
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.of(
                new DecryptedByokConfig("openai", "gpt-synthetic", null, "sk-synthetic-not-a-key")));
    }

    private static LlmCompletionResult byokResult(String content) {
        return new LlmCompletionResult(new LlmRequest("sys", List.of(), 800, 0.3),
                new LlmResponse(content, 40, 10, 50, "openai", "gpt-synthetic", 3L), LlmSource.BYOK_USER);
    }

    @Test
    void noUser_orNoConfig_returnsThePlatformClient() {
        ChatClient platform = ScriptedChatModel.replying("x").client();
        when(llmRouter.chatClient(isNull(), isNull())).thenReturn(platform);
        when(configService.resolveForCall(USER, TENANT)).thenReturn(Optional.empty());

        assertThat(router.chatClientForUser(TENANT, null, "SALARY_SUGGESTION")).isSameAs(platform);
        assertThat(router.chatClientForUser(TENANT, USER, "SALARY_SUGGESTION")).isSameAs(platform);
        verify(configService, never()).recordTestResult(anyLong(), anyBoolean(), any());
    }

    @Test
    void byok_callsTheUsersModelThroughTheFacade_andRecordsSuccess() {
        userHasByok();
        when(llmRouter.completeWithByokModel(eq(TENANT), eq(USER), eq("LINKEDIN_POST_DRAFT"), any(ByokModelSpec.class),
                eq("System."), anyList())).thenReturn(byokResult("A synthetic post."));

        ChatClient client = router.chatClientForUser(TENANT, USER, "LINKEDIN_POST_DRAFT");
        StructuredCall.TextReply reply = StructuredCall.text(client, new AiProperties(), TENANT, USER,
                "LINKEDIN_POST_DRAFT", "System.", "Write a post.");

        assertThat(reply.content()).isEqualTo("A synthetic post.");
        assertThat(reply.source()).isEqualTo(LlmSource.BYOK_USER);
        assertThat(reply.response().tokensUsed()).isEqualTo(50);
        ArgumentCaptor<ByokModelSpec> spec = ArgumentCaptor.forClass(ByokModelSpec.class);
        verify(llmRouter).completeWithByokModel(eq(TENANT), eq(USER), eq("LINKEDIN_POST_DRAFT"), spec.capture(),
                eq("System."), anyList());
        assertThat(spec.getValue().provider()).isEqualTo("openai");
        assertThat(spec.getValue().model()).isEqualTo("gpt-synthetic");
        verify(configService).recordTestResult(USER, true, null);
        verify(llmRouter, never()).chatClient(any(), any());
    }

    @Test
    void byokFailure_recordsTheMappedErrorCode_andRethrows() {
        userHasByok();
        LlmUnavailableException failure = new LlmUnavailableException("AI service temporarily unavailable",
                HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "Unauthorized", null, null, null));
        when(llmRouter.completeWithByokModel(anyLong(), anyLong(), anyString(), any(ByokModelSpec.class), any(),
                anyList())).thenThrow(failure);

        ChatClient client = router.chatClientForUser(TENANT, USER, "JOB_POSTING_AI");

        assertThatThrownBy(() -> StructuredCall.text(client, new AiProperties(), TENANT, USER, "JOB_POSTING_AI",
                "System.", "Go.")).isSameAs(failure);
        verify(configService).recordTestResult(USER, false, "INVALID_API_KEY");
    }

    @Test
    void byokOverCap_throwsBeforeAnyCall() {
        userHasByok();
        when(usage.getMonthlyTokensForUser(USER)).thenReturn(2_000_000L);

        assertThatThrownBy(() -> router.chatClientForUser(TENANT, USER, "SALARY_SUGGESTION"))
                .isInstanceOf(ByokBudgetExceededException.class);
        verify(llmRouter, never()).completeWithByokModel(any(), any(), any(), any(), any(), any());
        verify(configService, never()).recordTestResult(anyLong(), anyBoolean(), any());
    }
}
