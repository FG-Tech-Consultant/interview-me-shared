package com.interviewme.contract.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.structured.ScriptedChatModel;

import static org.mockito.ArgumentMatchers.isNull;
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
 * <p>impl/spring-ai: {@link JudgeClient} (→ {@code JudgeChatCalls}, {@code ChatClient.entity(..)})
 * over a real {@code ChatClient} whose model answers {@code raw}; {@code null} = the model
 * throws {@link LlmUnavailableException}.
 */
public final class StructuredFixtures {

    private StructuredFixtures() {
    }

    /** The judge's parsed reply for {@code raw}, or null when it holds no usable JSON / the call failed. */
    public static JsonNode judge(String raw) {
        LlmRouterService router = mock(LlmRouterService.class);
        ScriptedChatModel model = raw == null
                ? ScriptedChatModel.failing(new LlmUnavailableException("AI service temporarily unavailable"))
                : ScriptedChatModel.replying(raw);
        when(router.chatClient(isNull(), isNull())).thenAnswer(inv -> model.client());
        return new JudgeClient(router, new AiProperties()).askJson(1L, "Grade the answer.", "Question and answer.");
    }
}
