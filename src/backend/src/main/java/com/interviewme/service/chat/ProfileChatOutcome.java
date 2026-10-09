package com.interviewme.service.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.exception.LlmUnavailableException;

import java.util.List;

/**
 * Spec 053 C-005 — what the engine produced for one turn.
 *
 * @param retrievedContext the CONTEXT block actually sent (after the empty-context fallback)
 * @param ragMs            retrieval wall time
 * @param systemPrompt     the system prompt actually sent ({@code ""} when no LLM call was made)
 * @param history          the outgoing message list (with the turn reminder / input rewrites)
 * @param completion       request + response + source; null when {@link #degraded()}
 * @param failure          the LLM outage; null on success
 */
public record ProfileChatOutcome(
        String retrievedContext,
        long ragMs,
        String systemPrompt,
        List<LlmChatMessage> history,
        LlmCompletionResult completion,
        LlmUnavailableException failure
) {
    public static ProfileChatOutcome answered(String retrievedContext, long ragMs, String systemPrompt,
                                              List<LlmChatMessage> history, LlmCompletionResult completion) {
        return new ProfileChatOutcome(retrievedContext, ragMs, systemPrompt, history, completion, null);
    }

    public static ProfileChatOutcome unavailable(String retrievedContext, long ragMs, String systemPrompt,
                                                 List<LlmChatMessage> history, LlmUnavailableException failure) {
        return new ProfileChatOutcome(retrievedContext, ragMs, systemPrompt, history, null, failure);
    }

    /** True when the LLM was unavailable and the caller must take the degraded path. */
    public boolean degraded() {
        return failure != null;
    }
}
