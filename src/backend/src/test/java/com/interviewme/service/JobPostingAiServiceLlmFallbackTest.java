package com.interviewme.service;

import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.lc4j.structured.FacadeChatModel;
import com.interviewme.lc4j.structured.ScriptedChatModel;
import com.interviewme.dto.job.AiJobDescriptionRequest;
import com.interviewme.dto.job.AiJobDescriptionResponse;
import com.interviewme.model.AiPromptSlot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/**
 * Spec 038 / ADR-008 — verifies the {@code GRACEFUL_FALLBACK} contract on
 * {@link JobPostingAiService#generateJobDescription(Long, Long, AiJobDescriptionRequest)}.
 *
 * <p>The service must catch {@link LlmUnavailableException} and return a
 * {@link AiJobDescriptionResponse} with {@code source=FALLBACK} so the
 * job-creation wizard's description step can render the manual-entry
 * affordance instead of a 5xx mid-flow.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("JobPostingAiService — Spec 038 GRACEFUL_FALLBACK contract")
class JobPostingAiServiceLlmFallbackTest {

    @Mock private LlmRouterService llmRouter;
    @Mock private ByokAwareLlmRouter byokAwareRouter;
    @Mock private AiPromptResolverService promptResolver;
    @Mock private LocaleResolverService localeResolver;

    @InjectMocks
    private JobPostingAiService service;

    private static final Long TENANT_ID = 100L;

    private static AiJobDescriptionRequest request() {
        return new AiJobDescriptionRequest(
            "Senior Backend",
            null, null, null, null,
            null, null, null, null, null, null, null, null, null);
    }

    @BeforeEach
    void resolverDefaults() {
        when(promptResolver.resolve(eq(TENANT_ID), eq(AiPromptSlot.JOB_DESCRIPTION)))
            .thenReturn("system prompt");
        when(localeResolver.resolve(eq(TENANT_ID), any())).thenReturn("en");
    }

    @Test
    @DisplayName("returns FALLBACK response when LLM throws LlmUnavailableException (no userId path)")
    void returnsFallbackWhenLlmUnavailableNoUser() {
        when(llmRouter.chatModel(isNull(), isNull()))
            .thenReturn(ScriptedChatModel.failing(new LlmUnavailableException("proxy down")));

        AiJobDescriptionResponse response = service.generateJobDescription(TENANT_ID, null, request());

        assertThat(response.source()).isEqualTo(AiJobDescriptionResponse.Source.FALLBACK);
        assertThat(response.description()).isNull();
        assertThat(response.requirements()).isNull();
        assertThat(response.benefits()).isNull();
        assertThat(response.suggestedSkills()).isNull();
        assertThat(response.reason()).isNotNull().contains("manually");
    }

    @Test
    @DisplayName("returns FALLBACK response when LLM throws LlmUnavailableException (BYOK userId path)")
    void returnsFallbackWhenLlmUnavailableBYOK() {
        when(byokAwareRouter.chatModelForUser(eq(TENANT_ID), eq(7L), eq("JOB_POSTING_AI")))
            .thenReturn(new FacadeChatModel(LlmSource.BYOK_USER, (system, history) -> {
                throw new LlmUnavailableException("BYOK provider down");
            }));

        AiJobDescriptionResponse response = service.generateJobDescription(TENANT_ID, 7L, request());

        assertThat(response.source()).isEqualTo(AiJobDescriptionResponse.Source.FALLBACK);
        assertThat(response.description()).isNull();
    }

    @Test
    @DisplayName("does NOT bubble the LlmUnavailableException — controller never sees a 5xx")
    void doesNotBubbleLlmUnavailableException() {
        when(llmRouter.chatModel(isNull(), isNull()))
            .thenReturn(ScriptedChatModel.failing(new LlmUnavailableException("any reason")));

        // The mere fact this returns instead of throwing is the contract.
        AiJobDescriptionResponse response = service.generateJobDescription(TENANT_ID, null, request());
        assertThat(response).isNotNull();
        assertThat(response.source()).isEqualTo(AiJobDescriptionResponse.Source.FALLBACK);
    }
}
