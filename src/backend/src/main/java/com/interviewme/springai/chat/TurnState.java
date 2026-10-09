package com.interviewme.springai.chat;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.prompt.Prompt;

/**
 * Spec 053 S-043 — what one profile-chat turn produced on its way through the advisor chain:
 * the retrieval result and assembled system prompt ({@link ProfileRagAdvisor}) and the exact
 * prompt that left the pipeline for the model ({@link Captor}). The engine reads it back to
 * build {@code ProfileChatOutcome} on success and on an LLM outage alike. One instance per
 * turn; a turn runs on one thread.
 */
final class TurnState {

    private String retrievedContext = "";
    private long ragMs;
    private String systemPrompt = "";
    private Prompt outgoing;

    void retrieved(String retrievedContext, long ragMs, String systemPrompt) {
        this.retrievedContext = retrievedContext;
        this.ragMs = ragMs;
        this.systemPrompt = systemPrompt;
    }

    String retrievedContext() {
        return retrievedContext;
    }

    long ragMs() {
        return ragMs;
    }

    String systemPrompt() {
        return systemPrompt;
    }

    /** The prompt handed to usage tracking / the fake harness / the model, or null if the call never got there. */
    Prompt outgoing() {
        return outgoing;
    }

    /**
     * Innermost of the engine's advisors (after the turn reminder, before
     * {@code UsageTrackingAdvisor} at 0): records the outgoing prompt, i.e. the request the
     * audit must show (system prompt, history window, input rewrite, reminder).
     */
    static final class Captor implements CallAdvisor {

        static final int ORDER = -1;

        private final TurnState state;

        Captor(TurnState state) {
            this.state = state;
        }

        @Override
        public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
            state.outgoing = request.prompt();
            return chain.nextCall(request);
        }

        @Override
        public String getName() {
            return "OutgoingPromptCaptor";
        }

        @Override
        public int getOrder() {
            return ORDER;
        }
    }
}
