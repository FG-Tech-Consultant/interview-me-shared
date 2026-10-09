package com.interviewme.contract.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.JudgeClient;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.lc4j.structured.ScriptedChatModel;
import com.interviewme.aichat.service.LlmRouterService;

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
 * <p>impl/langchain4j: {@link JudgeClient} → {@code JudgeAssistant} (AiServices) over the
 * router's {@code chatModel(..)} accessor, here a scripted LangChain4j model that answers
 * {@code raw} (or throws {@link LlmUnavailableException}, as the routing model does).
 */
public final class StructuredFixtures {

    private StructuredFixtures() {
    }

    /** The judge's parsed reply for {@code raw}, or null when it holds no usable JSON / the call failed. */
    public static JsonNode judge(String raw) {
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel(nullable(String.class), nullable(String.class))).thenReturn(
                ScriptedChatModel.of(raw, new LlmUnavailableException("AI service temporarily unavailable")));
        return new JudgeClient(router, new AiProperties()).askJson(1L, "Grade the answer.", "Question and answer.");
    }
}
