package com.interviewme.contract.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 C-010 — PER-BRANCH fixture, ai-chat half (owner on the impl branches:
 * WP-CALLERS). Feeds a raw model reply through the RAGAS judge's real call path and
 * returns what the judge parsed.
 *
 * <p>The public API is part of the contract. A {@code null} raw reply means "the LLM call
 * failed".
 *
 * <p>main: {@link JudgeClient} over a router mock that returns {@code raw}.
 */
public final class StructuredFixtures {

    private StructuredFixtures() {
    }

    /** The judge's parsed reply for {@code raw}, or null when it holds no usable JSON / the call failed. */
    public static JsonNode judge(String raw) {
        LlmRouterService router = mock(LlmRouterService.class);
        if (raw == null) {
            when(router.completeWithRequestAudited(nullable(Long.class), nullable(Long.class), nullable(String.class),
                    nullable(String.class), nullable(String.class), nullable(String.class), any()))
                    .thenThrow(new LlmUnavailableException("AI service temporarily unavailable"));
        } else {
            when(router.completeWithRequestAudited(nullable(Long.class), nullable(Long.class), nullable(String.class),
                    nullable(String.class), nullable(String.class), nullable(String.class), any()))
                    .thenReturn(new LlmCompletionResult(
                            new LlmRequest("judge", List.of(), 800, 0.0),
                            new LlmResponse(raw, 100, 20, 120, "contract", "contract-model", 5L),
                            LlmSource.PLATFORM_PROXY));
        }
        return new JudgeClient(router, new AiProperties()).askJson(1L, "Grade the answer.", "Question and answer.");
    }
}
