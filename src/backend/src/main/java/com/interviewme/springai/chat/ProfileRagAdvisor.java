package com.interviewme.springai.chat;

import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.guardrail.UserTurns;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfileChatTurn;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 S-043 — the retrieval step of one profile-chat turn, as a per-call
 * {@link CallAdvisor} between the guardrail ({@code -300}) and the turn reminder
 * ({@code -100}).
 *
 * <p>It runs INSIDE the chain on purpose: the input guardrail must be able to block the
 * turn before any retrieval happens, and a PII rewrite must reach the retrieval query (both
 * pinned by {@code GuardrailEngineContractTest}). So the query is the outgoing last user
 * turn as the guardrail left it, and the reminder (appended later) never reaches it.
 *
 * <p>Retrieval goes through {@link RagService} (the stable seam: strategy fallback chain,
 * {@code RagTrace}, stage events), NOT a chat-attached {@code RetrievalAugmentationAdvisor}
 * (tasks.md Notes #6). The body is main's: an exception becomes "No specific information
 * available."; an empty or sentinel CONTEXT becomes the profile-fallback instruction; the
 * system prompt is assembled with the retrieved CONTEXT as a template value and set as the
 * prompt's system message.
 */
@Slf4j
final class ProfileRagAdvisor implements CallAdvisor {

    static final int ORDER = -200;

    static final String EMPTY_CONTEXT_FALLBACK = "No additional profile documents matched this question. "
            + "Answer using the CANDIDATE PROFILE section above (headline, summary, location, languages). "
            + "If the answer is not there either, say in persona that this detail is not in the candidate's "
            + "public profile and invite a question about their experience, skills, or projects.";

    private final RagService ragService;
    private final ProfileChatPromptAssembler assembler;
    private final ProfileChatTurn turn;
    private final RagTrace ragTrace;
    private final TurnState state;

    ProfileRagAdvisor(RagService ragService, ProfileChatPromptAssembler assembler, ProfileChatTurn turn,
                      RagTrace ragTrace, TurnState state) {
        this.ragService = ragService;
        this.assembler = assembler;
        this.turn = turn;
        this.ragTrace = ragTrace;
        this.state = state;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String question = UserTurns.lastUserText(request.prompt());
        Long tenantId = turn.tenantId();

        // 1. RAG. Spec 042 — an explicit strategy (test-mode selector) picks one pipeline generation.
        String retrievedContext;
        long ragStartNanos = System.nanoTime();
        try {
            retrievedContext = turn.ragStrategy() != null
                    ? ragService.retrieveWithStrategy(tenantId, question, turn.ragStrategy(), ragTrace, turn.ragOptions())
                    : ragService.retrieveContext(tenantId, question, ragTrace, turn.ragOptions());
        } catch (Exception e) {
            log.warn("RAG retrieval failed, proceeding without context: {}", e.getMessage());
            retrievedContext = "No specific information available.";
            ragTrace.addWarning("retrievalException");
        }
        // Empty-context fallback (an empty/sentinel CONTEXT made the model break persona).
        if (retrievedContext == null || retrievedContext.isBlank()
                || retrievedContext.strip().equalsIgnoreCase("No specific information available.")
                || retrievedContext.strip().equalsIgnoreCase("No relevant information found.")) {
            retrievedContext = EMPTY_CONTEXT_FALLBACK;
            ragTrace.addWarning("emptyContextFallback");
        }
        long ragMs = (System.nanoTime() - ragStartNanos) / 1_000_000;

        // 3. System prompt. Spec 045 — test-mode toggles (empty on the visitor path).
        Set<String> disabled = turn.disabledGuardrails();
        if (!disabled.isEmpty()) {
            ragTrace.addWarning("guardrailsDisabled:" + String.join(",", disabled));
        }
        String experimental = turn.experimentalGuardrail();
        String systemPrompt = assembler.systemPrompt(turn.facts(), retrievedContext, disabled, experimental);
        if (experimental != null && !experimental.isBlank()) {
            ragTrace.addWarning("experimentalGuardrail");
        }
        state.retrieved(retrievedContext, ragMs, systemPrompt);

        return chain.nextCall(request.mutate().prompt(withSystem(request.prompt(), systemPrompt)).build());
    }

    /** The assembled prompt as THE system message, first (the history carries user/assistant turns only). */
    private static Prompt withSystem(Prompt prompt, String systemPrompt) {
        List<Message> messages = new ArrayList<>(prompt.getInstructions().size() + 1);
        messages.add(new SystemMessage(systemPrompt));
        for (Message m : prompt.getInstructions()) {
            if (!(m instanceof SystemMessage)) messages.add(m);
        }
        return prompt.mutate().messages(messages).build();
    }

    @Override
    public String getName() {
        return "ProfileRagAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
