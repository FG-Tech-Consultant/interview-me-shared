package com.interviewme.service.chat;

import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.RagStrategy;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Spec 053 C-005 — one visitor turn as the engine sees it. Test-mode gating (Spec 042-047)
 * is already applied by the caller: on the visitor path {@code ragStrategy} and
 * {@code experimentalGuardrail} are null, {@code disabledGuardrails} is empty and
 * {@code ragOptions} are the defaults.
 *
 * @param tenantId              profile tenant
 * @param ownerUserId           profile owner (usage attribution), may be null
 * @param facts                 candidate fields rendered in the system prompt
 * @param sessionId             chat session (history source)
 * @param question              the visitor's message, as stored
 * @param ragStrategy           explicit retrieval strategy (test mode) or null for the default pipeline
 * @param ragOptions            retrieval overrides
 * @param freshContext          send only the question, no history (test mode)
 * @param disabledGuardrails    Spec 045 toggles (test mode), never null
 * @param experimentalGuardrail candidate guardrail text appended to the prompt (test mode) or null
 */
public record ProfileChatTurn(
        Long tenantId,
        Long ownerUserId,
        ProfilePromptFacts facts,
        Long sessionId,
        String question,
        RagStrategy ragStrategy,
        RagOptions ragOptions,
        boolean freshContext,
        Set<String> disabledGuardrails,
        String experimentalGuardrail
) {
    public ProfileChatTurn {
        disabledGuardrails = disabledGuardrails == null ? Set.of()
                : Collections.unmodifiableSet(new HashSet<>(disabledGuardrails));
        ragOptions = ragOptions == null ? RagOptions.defaults() : ragOptions;
    }
}
