package com.interviewme.service.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.NoopLlmObservability;
import com.interviewme.aichat.observability.ObservationLevel;
import com.interviewme.aichat.observability.ObservationType;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.service.RagTraceExport;
import com.interviewme.service.TenantSettingsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Spec 053 C-005 — the hand-rolled profile-chat pipeline on {@code main}, extracted from
 * {@code ChatService.doProcessInternal} with no behaviour change: retrieval, empty-context
 * fallback, history window, system prompt, sandwich turn reminder and the LLM call.
 *
 * <p>Guardrails are prompt text ONLY ({@code rag-instructions.json} blocks assembled by
 * {@link ProfileChatPromptAssembler} plus the user-turn reminder); the model applies them.
 * There is deliberately no input classifier, no pre-emptive block, no PII redaction and no
 * output rewriting in the request path (cost and over-blocking).
 */
@Service
@Slf4j
public class ManualProfileChatEngine implements ProfileChatEngine {

    private static final String REQUEST_KIND = "PROFILE_CHAT";

    private final RagService ragService;
    private final LlmRouterService llmRouter;
    private final TenantSettingsService tenantSettingsService;
    private final ChatMessageRepository messageRepository;
    private final AiProperties aiProperties;
    private final ProfileChatPromptAssembler promptAssembler;
    /**
     * impl/langfuse — retrieval and rendered guardrails become observations of the turn
     * trace that {@code ChatService} opened. No-op when Langfuse is disabled.
     */
    private final LlmObservability observability;

    /** Test/legacy constructor — observability off. */
    public ManualProfileChatEngine(RagService ragService,
                                   LlmRouterService llmRouter,
                                   TenantSettingsService tenantSettingsService,
                                   ChatMessageRepository messageRepository,
                                   AiProperties aiProperties,
                                   ProfileChatPromptAssembler promptAssembler) {
        this(ragService, llmRouter, tenantSettingsService, messageRepository, aiProperties,
                promptAssembler, NoopLlmObservability.INSTANCE);
    }

    @Autowired
    public ManualProfileChatEngine(RagService ragService,
                                   LlmRouterService llmRouter,
                                   TenantSettingsService tenantSettingsService,
                                   ChatMessageRepository messageRepository,
                                   AiProperties aiProperties,
                                   ProfileChatPromptAssembler promptAssembler,
                                   LlmObservability observability) {
        this.observability = observability;
        this.ragService = ragService;
        this.llmRouter = llmRouter;
        this.tenantSettingsService = tenantSettingsService;
        this.messageRepository = messageRepository;
        this.aiProperties = aiProperties;
        this.promptAssembler = promptAssembler;
    }

    @Override
    public ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace ragTrace, Consumer<StageEvent> stages) {
        Long tenantId = turn.tenantId();
        Set<String> disabledGuardrails = turn.disabledGuardrails();

        // 1. RAG: retrieve relevant public content. Spec 042 — an explicit strategy
        // (test-mode selector) picks one pipeline generation.
        String retrievedContext;
        long ragStartNanos = System.nanoTime();
        // impl/langfuse — retrieval is a RETRIEVER observation; RAG side-calls (multi-query,
        // HyDE, rerank, compression) nest under it as generations because it is current.
        try (ObservedSpan retrieval = observability.startObservation("rag.retrieve", ObservationType.RETRIEVER)) {
            retrieval.input(turn.question());
            try {
                retrievedContext = turn.ragStrategy() != null
                        ? ragService.retrieveWithStrategy(tenantId, turn.question(), turn.ragStrategy(), ragTrace, turn.ragOptions())
                        : ragService.retrieveContext(tenantId, turn.question(), ragTrace, turn.ragOptions());
            } catch (Exception e) {
                log.warn("RAG retrieval failed, proceeding without context: {}", e.getMessage());
                retrievedContext = "No specific information available.";
                ragTrace.addWarning("retrievalException");
                retrieval.error(e);
            }
            RagTraceExport.annotate(retrieval, ragTrace);
        }
        // Empty-context fallback — an empty/sentinel CONTEXT ("No specific information
        // available." from RagService, "No relevant information found." from the
        // compression LLM) made the model break persona. Replace it with an instruction
        // to answer from the CANDIDATE PROFILE section, which always carries
        // headline/summary.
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

        // 2. Conversation history. Spec 043 — freshContext (test mode) sends ONLY the
        //    current question so strategies can be compared cleanly.
        List<LlmChatMessage> history = loadHistory(turn);

        // 3. System prompt. Spec 045 — test-mode guardrail disables (the caller passes
        //    an empty set on the visitor path, so it ALWAYS applies all guardrails).
        if (!disabledGuardrails.isEmpty()) {
            ragTrace.addWarning("guardrailsDisabled:" + String.join(",", disabledGuardrails));
        }
        String experimental = turn.experimentalGuardrail();
        String systemPrompt = promptAssembler.systemPrompt(turn.facts(), retrievedContext,
                disabledGuardrails, experimental);
        if (experimental != null && !experimental.isBlank()) {
            ragTrace.addWarning("experimentalGuardrail");
        }

        // Sandwich defense — platform reminder appended to the last user message of the
        // OUTGOING copy only (nothing stored changes).
        List<LlmChatMessage> reinforced = promptAssembler.withTurnReminder(history, disabledGuardrails);
        boolean sandwichReminder = reinforced != history; // same list back = nothing appended
        history = reinforced;

        // impl/langfuse — guardrails are prompt text, not a runtime check (Spec 052/053).
        // What is observable is WHICH rails were rendered: a GUARDRAIL observation records
        // toggles, the experimental A/B text and the sandwich reminder, so a bypass found
        // in Langfuse can be tied to the exact rail configuration.
        boolean hasExperimental = experimental != null && !experimental.isBlank();
        try (ObservedSpan rails = observability.startObservation("guardrails.prompt", ObservationType.GUARDRAIL)) {
            rails.metadata("prompt_hash", promptAssembler.templateHash())
                .metadata("disabled", disabledGuardrails.isEmpty() ? "none" : String.join(",", new TreeSet<>(disabledGuardrails)))
                .metadata("sandwich_reminder", sandwichReminder)
                .metadata("experimental", hasExperimental);
            if (hasExperimental) {
                rails.input(experimental.strip());
            }
            if (!disabledGuardrails.isEmpty() || hasExperimental) {
                rails.level(ObservationLevel.WARNING, "test mode: guardrail set differs from the visitor path");
            }
        }

        // 4. Tenant AI provider preferences + LLM call.
        String providerOverride = tenantSettingsService.getAiProvider(tenantId).orElse(null);
        String modelOverride = tenantSettingsService.getAiChatModel(tenantId).orElse(null);
        LlmCompletionResult completionResult;
        try {
            // Wave 39 — tag llm_usage_event rows with PROFILE_CHAT; userId is the
            // profile owner, passed for usage attribution.
            completionResult = llmRouter.completeWithRequestAudited(
                    tenantId, turn.ownerUserId(), REQUEST_KIND,
                    providerOverride, modelOverride, systemPrompt, history);
        } catch (LlmUnavailableException e) {
            return ProfileChatOutcome.unavailable(retrievedContext, ragMs, systemPrompt, history, e);
        }
        LlmResponse llmResponse = completionResult.response();

        // Spec 044 — stream the final answer latency + provider as the last stage row,
        // right before the terminal message event.
        if (stages != null) {
            // Spec 046 — provider/model (e.g. "openai/claude-sonnet-4").
            String llmLabel = llmResponse.model() != null && !llmResponse.model().isBlank()
                    ? llmResponse.provider() + "/" + llmResponse.model()
                    : llmResponse.provider();
            ragTrace.addStageLatency("llmAnswer", llmResponse.latencyMs(), llmLabel);
        }

        return ProfileChatOutcome.answered(retrievedContext, ragMs, systemPrompt, history, completionResult);
    }

    private List<LlmChatMessage> loadHistory(ProfileChatTurn turn) {
        if (turn.freshContext()) {
            return HistoryWindow.select(List.of(), 0, true, turn.question());
        }
        // Spec 043 — window size is configurable (ai.chat.max-context-messages).
        int limit = Math.max(1, aiProperties.getChat().getMaxContextMessages());
        List<ChatMessage> recent = messageRepository.findBySessionIdOrderByCreatedAtDesc(
                turn.sessionId(), PageRequest.of(0, limit));
        return HistoryWindow.select(recent, limit, false, turn.question());
    }
}
