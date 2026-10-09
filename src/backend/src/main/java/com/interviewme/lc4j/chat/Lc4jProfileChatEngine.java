package com.interviewme.lc4j.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.lc4j.guardrail.GuardrailTurn;
import com.interviewme.aichat.lc4j.guardrail.ProfileInputGuardrails;
import com.interviewme.aichat.lc4j.memory.ProfileChatMemoryProvider;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfileChatTurn;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.guardrail.OutputGuardrailException;
import dev.langchain4j.service.AiServices;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spec 053 L-043 — the profile chat on LangChain4j: the {@link ProfileChatEngine} bean of this
 * branch (main's {@code ManualProfileChatEngine} is gone). Same turn semantics as main:
 *
 * <ol>
 *   <li><b>Input guardrails</b> — anti-injection, scope, PII as LangChain4j {@code InputGuardrail}s
 *       run by the framework's executor ({@link ProfileInputGuardrails}) <em>before</em> retrieval:
 *       a fatal result answers the turn with the policy's reply (no retrieval, no LLM call, no usage
 *       row); a rewrite changes the retrieval query and the outgoing message only.</li>
 *   <li><b>Retrieval</b> through the stable {@link RagService} seam (tasks.md Notes #6: no
 *       {@code retrievalAugmentor}, so the strategy fallback chain, {@code RagTrace} and the
 *       system-prompt placement stay identical), plus main's empty-context fallback.</li>
 *   <li><b>System prompt</b> from {@link ProfileChatPromptAssembler} (LangChain4j
 *       {@code PromptTemplate}s underneath), handed to the assistant as the
 *       {@code {{systemPrompt}}} value.</li>
 *   <li><b>The call</b> — an AiServices {@link ProfileChatAssistant} per turn: history from the
 *       read-only chat memory ({@link ProfileChatMemoryProvider}), the sandwich reminder appended to
 *       the outgoing user message only, {@code @OutputGuardrails} identity / no-markdown / PII, the
 *       model routed through {@link LlmRouterService} ({@link RouterChatModel}). The framework
 *       persists nothing; {@code ChatService} stores the turn as on main.</li>
 *   <li><b>Outage</b> — {@link LlmUnavailableException} (or any framework exception around the call)
 *       becomes {@link ProfileChatOutcome#unavailable}, so {@code ChatService}'s degraded reply and
 *       coin refund work unchanged.</li>
 * </ol>
 *
 * <p>The constructor depends on {@link LlmRouterService}, which is how
 * {@code LlmResilienceContractValidator} recognises the LLM-backed endpoint behind it.
 */
@Service
@Slf4j
public class Lc4jProfileChatEngine implements ProfileChatEngine {

    /** Provider/model label of a reply produced by a blocking input guardrail. */
    public static final String GUARDRAIL_PROVIDER = "guardrail";

    static final String REQUEST_KIND = "PROFILE_CHAT";

    /** Memory id used when a turn has no session (never matches a stored session). */
    static final String NO_SESSION = "no-session";

    private final RagService ragService;
    private final LlmRouterService llmRouter;
    private final TenantSettingsService tenantSettingsService;
    private final ProfileChatMemoryProvider memoryProvider;
    private final ProfileChatPromptAssembler promptAssembler;
    private final ProfileInputGuardrails inputGuardrails = new ProfileInputGuardrails();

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
        Object memoryId = turn.sessionId() != null ? turn.sessionId() : NO_SESSION;
        GuardrailTurn guardrails = GuardrailTurn.of(disabledGuardrails, promptAssembler.offTopicResponse(),
                ragTrace::addWarning);

        // 0. Input guardrails. A block short-circuits the whole pipeline.
        ProfileInputGuardrails.Outcome screened = inputGuardrails.screen(turn.question(), memoryId, guardrails);
        if (screened instanceof ProfileInputGuardrails.Outcome.Blocked blocked) {
            log.info("profile_chat input guardrail blocked tenantId={} policy={} reason={}",
                    tenantId, blocked.verdict().policy(), blocked.verdict().reason());
            return blockedOutcome(turn, blocked.verdict().replyText());
        }
        String outgoingQuestion = ((ProfileInputGuardrails.Outcome.Allowed) screened).question();

        // 1. RAG through the stable seam. Spec 042 — an explicit strategy picks one pipeline.
        String retrievedContext;
        long ragStartNanos = System.nanoTime();
        try {
            retrievedContext = turn.ragStrategy() != null
                    ? ragService.retrieveWithStrategy(tenantId, outgoingQuestion, turn.ragStrategy(), ragTrace, turn.ragOptions())
                    : ragService.retrieveContext(tenantId, outgoingQuestion, ragTrace, turn.ragOptions());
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

        // 2. System prompt (Spec 045 toggles; the visitor path passes an empty set).
        if (!disabledGuardrails.isEmpty()) {
            ragTrace.addWarning("guardrailsDisabled:" + String.join(",", disabledGuardrails));
        }
        String experimental = turn.experimentalGuardrail();
        String systemPrompt = promptAssembler.systemPrompt(turn.facts(), retrievedContext,
                disabledGuardrails, experimental);
        if (experimental != null && !experimental.isBlank()) {
            ragTrace.addWarning("experimentalGuardrail");
        }

        // 3. Sandwich defense: the reminder goes on the outgoing user message only. The memory
        //    store is read-only, so neither the rewrite nor the reminder is ever persisted.
        String userMessage = promptAssembler.withTurnReminder(
                List.of(new LlmChatMessage("user", outgoingQuestion)), disabledGuardrails).get(0).content();

        // 4. Tenant AI preferences + the AiServices call.
        String providerOverride = tenantSettingsService.getAiProvider(tenantId).orElse(null);
        String modelOverride = tenantSettingsService.getAiChatModel(tenantId).orElse(null);
        RouterChatModel model = new RouterChatModel(llmRouter, tenantId, turn.ownerUserId(), REQUEST_KIND,
                providerOverride, modelOverride);
        ProfileChatAssistant assistant = AiServices.builder(ProfileChatAssistant.class)
                .chatModel(model)
                .chatMemoryProvider(memoryProvider.forTurn(turn.freshContext()))
                .build();

        String answer;
        try {
            answer = assistant.answer(memoryId, systemPrompt, userMessage, guardrails.asInvocationParameters());
        } catch (OutputGuardrailException e) {
            // A fatal output guardrail (identity): answer in persona with the policy's reply.
            GuardrailTurn.Blocked verdict = guardrails.blocked().orElse(null);
            if (verdict == null || model.lastResult() == null) {
                return unavailable(retrievedContext, ragMs, systemPrompt, model, userMessage, e);
            }
            log.info("profile_chat output guardrail blocked tenantId={} policy={} reason={}",
                    tenantId, verdict.policy(), verdict.reason());
            answer = verdict.replyText();
        } catch (RuntimeException e) {
            LlmUnavailableException outage = outageOf(e);
            if (outage == null) {
                throw e;
            }
            return unavailable(retrievedContext, ragMs, systemPrompt, model, userMessage, outage);
        }

        LlmCompletionResult completionResult = model.lastResult();
        LlmResponse llmResponse = completionResult.response();

        // Spec 044/046 — the answer latency + provider/model as the last stage row.
        if (stages != null) {
            String llmLabel = llmResponse.model() != null && !llmResponse.model().isBlank()
                    ? llmResponse.provider() + "/" + llmResponse.model()
                    : llmResponse.provider();
            ragTrace.addStageLatency("llmAnswer", llmResponse.latencyMs(), llmLabel);
        }

        // 5. The output guardrails ran inside the call; carry their result into the audit response.
        completionResult = withAnswer(completionResult, answer);
        return ProfileChatOutcome.answered(retrievedContext, ragMs, systemPrompt,
                completionResult.request().messages(), completionResult);
    }

    /**
     * The LLM outage behind {@code e}: an {@link LlmUnavailableException} anywhere in the cause
     * chain, or a LangChain4j framework exception around the call (wrapped). {@code null} = not an
     * outage, propagate.
     */
    static LlmUnavailableException outageOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof LlmUnavailableException u) {
                return u;
            }
            if (t.getCause() == t) break;
        }
        if (e instanceof LangChain4jException) {
            return new LlmUnavailableException("AI service temporarily unavailable", e);
        }
        return null;
    }

    private static ProfileChatOutcome unavailable(String retrievedContext, long ragMs, String systemPrompt,
                                                  RouterChatModel model, String userMessage,
                                                  RuntimeException cause) {
        List<LlmChatMessage> history = model.lastSentHistory() != null
                ? model.lastSentHistory()
                : List.of(new LlmChatMessage("user", userMessage));
        LlmUnavailableException outage = cause instanceof LlmUnavailableException u ? u
                : new LlmUnavailableException("AI service temporarily unavailable", cause);
        return ProfileChatOutcome.unavailable(retrievedContext, ragMs, systemPrompt, history, outage);
    }

    /** The router's result with the guarded answer (unchanged result when the guardrails changed nothing). */
    private static LlmCompletionResult withAnswer(LlmCompletionResult result, String answer) {
        LlmResponse response = result.response();
        String raw = response.content();
        if (Objects.equals(raw, answer) || (raw == null && (answer == null || answer.isEmpty()))) {
            return result;
        }
        LlmResponse guarded = new LlmResponse(answer, response.inputTokens(), response.outputTokens(),
                response.totalTokens(), response.provider(), response.model(), response.latencyMs());
        return new LlmCompletionResult(result.request(), guarded, result.source());
    }

    /** A blocking input guardrail answers the turn itself: no retrieval, no LLM call, no usage row. */
    private static ProfileChatOutcome blockedOutcome(ProfileChatTurn turn, String replyText) {
        List<LlmChatMessage> history = List.of(new LlmChatMessage("user", turn.question()));
        LlmRequest request = new LlmRequest("", history, 0, 0.0, null,
                REQUEST_KIND, turn.ownerUserId(), turn.tenantId());
        LlmResponse response = new LlmResponse(replyText, 0, 0, 0,
                GUARDRAIL_PROVIDER, GUARDRAIL_PROVIDER, 0L);
        return ProfileChatOutcome.answered("", 0L, "", history,
                new LlmCompletionResult(request, response, LlmSource.PLATFORM_PROXY));
    }
}
