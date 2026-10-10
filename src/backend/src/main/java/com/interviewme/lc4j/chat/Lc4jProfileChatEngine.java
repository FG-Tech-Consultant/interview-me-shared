package com.interviewme.lc4j.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.lc4j.memory.ProfileChatMemoryProvider;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfileChatTurn;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.service.AiServices;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spec 053 L-043 — the profile chat on LangChain4j: the {@link ProfileChatEngine} bean of this
 * branch (main's {@code ManualProfileChatEngine} is gone). Same steps, order and messages as main:
 *
 * <ol>
 *   <li><b>Retrieval</b> through the stable {@link RagService} seam (no {@code retrievalAugmentor},
 *       so the strategy fallback chain, {@code RagTrace} and the system-prompt placement stay
 *       identical), plus main's empty-context fallback.</li>
 *   <li><b>History</b> — main's window rule (read through {@link ProfileChatMemoryProvider}),
 *       then the sandwich reminder appended to the last user message of the outgoing copy.</li>
 *   <li><b>System prompt</b> from {@link ProfileChatPromptAssembler}. Guardrails are prompt text
 *       only (the {@code rag-instructions.json} blocks + the reminder); the model applies them.
 *       There is no input classifier, block, redaction or output rewrite (owner review 1.1.0).</li>
 *   <li><b>The call</b> — an AiServices {@link ProfileChatAssistant} per turn: the earlier turns
 *       come from a per-turn chat memory, the last user message is the assistant's user message,
 *       and the model is routed through {@link LlmRouterService} ({@link RouterChatModel}). The
 *       framework persists nothing; {@code ChatService} stores the turn as on main.</li>
 *   <li><b>Outage</b> — {@link LlmUnavailableException} becomes
 *       {@link ProfileChatOutcome#unavailable}, so {@code ChatService}'s degraded reply and coin
 *       refund work unchanged.</li>
 * </ol>
 *
 * <p>The constructor depends on {@link LlmRouterService}, which is how
 * {@code LlmResilienceContractValidator} recognises the LLM-backed endpoint behind it.
 */
@Service
@Slf4j
public class Lc4jProfileChatEngine implements ProfileChatEngine {

    static final String REQUEST_KIND = "PROFILE_CHAT";

    /** Memory id used when a turn has no session. */
    static final String NO_SESSION = "no-session";

    private final RagService ragService;
    private final LlmRouterService llmRouter;
    private final TenantSettingsService tenantSettingsService;
    private final ProfileChatMemoryProvider memoryProvider;
    private final ProfileChatPromptAssembler promptAssembler;

    public Lc4jProfileChatEngine(RagService ragService,
                                 LlmRouterService llmRouter,
                                 TenantSettingsService tenantSettingsService,
                                 ProfileChatMemoryProvider memoryProvider,
                                 ProfileChatPromptAssembler promptAssembler) {
        this.ragService = ragService;
        this.llmRouter = llmRouter;
        this.tenantSettingsService = tenantSettingsService;
        this.memoryProvider = memoryProvider;
        this.promptAssembler = promptAssembler;
    }

    @Override
    public ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace ragTrace, Consumer<StageEvent> stages) {
        Long tenantId = turn.tenantId();
        Set<String> disabledGuardrails = turn.disabledGuardrails();

        // 1. RAG through the stable seam. Spec 042 — an explicit strategy picks one pipeline.
        String retrievedContext;
        long ragStartNanos = System.nanoTime();
        try {
            retrievedContext = turn.ragStrategy() != null
                    ? ragService.retrieveWithStrategy(tenantId, turn.question(), turn.ragStrategy(), ragTrace, turn.ragOptions())
                    : ragService.retrieveContext(tenantId, turn.question(), ragTrace, turn.ragOptions());
        } catch (Exception e) {
            log.warn("RAG retrieval failed, proceeding without context: {}", e.getMessage());
            retrievedContext = "No specific information available.";
            ragTrace.addWarning("retrievalException");
        }
        // Empty-context fallback (an empty/sentinel CONTEXT made the model break persona).
        if (retrievedContext == null || retrievedContext.isBlank()
                || retrievedContext.strip().equalsIgnoreCase("No specific information available.")
                || retrievedContext.strip().equalsIgnoreCase("No relevant information found.")) {
            retrievedContext = "No additional profile documents matched this question. "
                    + "Answer using the CANDIDATE PROFILE section above (headline, summary, location, languages). "
                    + "If the answer is not there either, say in persona that this detail is not in the candidate's "
                    + "public profile and invite a question about their experience, skills, or projects.";
            ragTrace.addWarning("emptyContextFallback");
        }
        long ragMs = (System.nanoTime() - ragStartNanos) / 1_000_000;

        // 2. Conversation history (main's window rule). Spec 043 — freshContext sends ONLY the question.
        List<LlmChatMessage> history = turn.freshContext()
                ? HistoryWindow.select(List.of(), 0, true, turn.question())
                : memoryProvider.window(turn.sessionId());

        // 3. System prompt (Spec 045 toggles; the visitor path passes an empty set).
        if (!disabledGuardrails.isEmpty()) {
            ragTrace.addWarning("guardrailsDisabled:" + String.join(",", disabledGuardrails));
        }
        String experimental = turn.experimentalGuardrail();
        String systemPrompt = promptAssembler.systemPrompt(turn.facts(), retrievedContext,
                disabledGuardrails, experimental);
        if (experimental != null && !experimental.isBlank()) {
            ragTrace.addWarning("experimentalGuardrail");
        }

        // Sandwich defense — reminder on the last user message of the OUTGOING copy only.
        history = promptAssembler.withTurnReminder(history, disabledGuardrails);

        // 4. Tenant AI preferences + the call.
        String providerOverride = tenantSettingsService.getAiProvider(tenantId).orElse(null);
        String modelOverride = tenantSettingsService.getAiChatModel(tenantId).orElse(null);
        RouterChatModel model = new RouterChatModel(llmRouter, tenantId, turn.ownerUserId(), REQUEST_KIND,
                providerOverride, modelOverride);

        LlmCompletionResult completionResult;
        try {
            call(model, turn, systemPrompt, history);
            completionResult = model.lastResult();
        } catch (RuntimeException e) {
            LlmUnavailableException outage = outageOf(e);
            if (outage == null) {
                throw e;
            }
            return ProfileChatOutcome.unavailable(retrievedContext, ragMs, systemPrompt, history, outage);
        }
        LlmResponse llmResponse = completionResult.response();

        // Spec 044/046 — the answer latency + provider/model as the last stage row.
        if (stages != null) {
            String llmLabel = llmResponse.model() != null && !llmResponse.model().isBlank()
                    ? llmResponse.provider() + "/" + llmResponse.model()
                    : llmResponse.provider();
            ragTrace.addStageLatency("llmAnswer", llmResponse.latencyMs(), llmLabel);
        }

        return ProfileChatOutcome.answered(retrievedContext, ragMs, systemPrompt, history, completionResult);
    }

    /**
     * Sends (system prompt, history) — exactly main's message list. Normal case: the history ends
     * with the visitor's user turn, so an AiServices assistant sends it as its user message on top of
     * a memory holding the earlier turns. When the window does not end with a user message (no
     * stored turn yet, or a trailing assistant row) AiServices cannot express the list, so the same
     * routed model is called with the list as is.
     */
    private void call(RouterChatModel model, ProfileChatTurn turn, String systemPrompt,
                             List<LlmChatMessage> history) {
        int last = history.size() - 1;
        if (last >= 0 && LlmMessageMapper.ROLE_USER.equals(history.get(last).role())
                && history.get(last).content() != null && systemPrompt != null && !systemPrompt.isBlank()) {
            Object memoryId = turn.sessionId() != null ? turn.sessionId() : NO_SESSION;
            ProfileChatAssistant assistant = AiServices.builder(ProfileChatAssistant.class)
                    .chatModel(model)
                    .chatMemoryProvider(memoryProvider.forTurn(history.subList(0, last)))
                    .build();
            assistant.answer(memoryId, systemPrompt, history.get(last).content());
            return;
        }
        List<ChatMessage> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(dev.langchain4j.data.message.SystemMessage.from(systemPrompt));
        }
        history.forEach(m -> messages.add(LlmMessageMapper.toChatMessage(m)));
        model.chat(ChatRequest.builder().messages(messages).build());
    }

    /** The {@link LlmUnavailableException} anywhere in the cause chain, or {@code null} (not an outage). */
    static LlmUnavailableException outageOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof LlmUnavailableException u) {
                return u;
            }
            if (t.getCause() == t) break;
        }
        return null;
    }
}
