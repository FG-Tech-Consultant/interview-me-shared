package com.interviewme.service.chat;

import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.service.RagTrace;

import java.util.function.Consumer;

/**
 * Spec 053 C-005 — the seam between the public profile chat's domain flow
 * ({@code ChatService}: billing, session, persistence, degraded fallback, audit) and the
 * AI pipeline (RAG, prompt assembly, history window, prompt-only guardrails, the LLM call).
 *
 * <p>{@code ChatService} is byte-identical on every branch; only the engine differs:
 * {@code ManualProfileChatEngine} on {@code main}, a LangChain4j and a Spring AI engine on
 * the impl branches.
 *
 * <p>Contract: an LLM outage ({@code LlmUnavailableException}) is NOT thrown — it is
 * returned as {@link ProfileChatOutcome#degraded()} together with whatever retrieval
 * produced, so the caller can still audit the turn. Any other exception propagates.
 */
public interface ProfileChatEngine {

    /**
     * Answers one visitor turn.
     *
     * @param turn   the question plus everything the pipeline needs
     * @param trace  the turn's pipeline trace (always collected; returned to the UI only in debug)
     * @param stages live stage sink (test-mode streaming), or {@code null}
     */
    ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace trace, Consumer<StageEvent> stages);
}
