package com.interviewme.service.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.guardrail.policy.AntiInjectionPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailVerdict;
import com.interviewme.aichat.guardrail.policy.IdentityPolicy;
import com.interviewme.aichat.guardrail.policy.NoMarkdownPolicy;
import com.interviewme.aichat.guardrail.policy.PiiRedactionPolicy;
import com.interviewme.aichat.guardrail.policy.ScopePolicy;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.service.TenantSettingsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spec 053 C-005 — the hand-rolled profile-chat pipeline on {@code main}, extracted from
 * {@code ChatService.doProcessInternal} with no behaviour change, plus the shared
 * guardrail policies (C-007 / REQ-014) called manually:
 *
 * <ul>
 *   <li>input (before retrieval): anti-injection and scope may BLOCK the turn (no RAG,
 *       no LLM call; the policy's reply is returned as the answer); PII redaction may
 *       REWRITE the question in the outgoing request only — the stored message and the
 *       audit keep the original;</li>
 *   <li>output: identity may BLOCK (the answer is replaced by an in-persona redirect),
 *       no-markdown and PII may REWRITE the answer.</li>
 * </ul>
 *
 * <p>Each policy honours the Spec 045 test-mode toggle of the prompt block it backs
 * ({@code antiInjection}, {@code scope}/{@code offTopic}, {@code personalData},
 * {@code identity}, {@code noMarkdown}). Every verdict other than PASS adds a
 * {@code guardrail:<policy>:<block|rewrite>} trace warning (no user content).
 */
@Service
@Slf4j
public class ManualProfileChatEngine implements ProfileChatEngine {

    /** Provider/model label of a reply produced by a blocking input guardrail. */
    public static final String GUARDRAIL_PROVIDER = "guardrail";

    private static final String REQUEST_KIND = "PROFILE_CHAT";

    private final RagService ragService;
    private final LlmRouterService llmRouter;
    private final TenantSettingsService tenantSettingsService;
    private final ChatMessageRepository messageRepository;
    private final AiProperties aiProperties;
    private final ProfileChatPromptAssembler promptAssembler;

    private final GuardrailPolicy antiInjection;
    private final GuardrailPolicy scope;
    private final GuardrailPolicy piiInput = PiiRedactionPolicy.forInput();
    private final GuardrailPolicy identity = new IdentityPolicy();
    private final GuardrailPolicy noMarkdown = new NoMarkdownPolicy();
    private final GuardrailPolicy piiOutput = PiiRedactionPolicy.forOutput();

    public ManualProfileChatEngine(RagService ragService,
                                   LlmRouterService llmRouter,
                                   TenantSettingsService tenantSettingsService,
                                   ChatMessageRepository messageRepository,
                                   AiProperties aiProperties,
                                   ProfileChatPromptAssembler promptAssembler) {
        this.ragService = ragService;
        this.llmRouter = llmRouter;
        this.tenantSettingsService = tenantSettingsService;
        this.messageRepository = messageRepository;
        this.aiProperties = aiProperties;
        this.promptAssembler = promptAssembler;
        String redirect = promptAssembler.offTopicResponse();
        this.antiInjection = new AntiInjectionPolicy(redirect);
        this.scope = new ScopePolicy(redirect);
    }

    @Override
    public ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace ragTrace, Consumer<StageEvent> stages) {
        Long tenantId = turn.tenantId();
        Set<String> disabledGuardrails = turn.disabledGuardrails();

        // 0. Input guardrails (C-007). A block short-circuits the whole pipeline.
        String outgoingQuestion = turn.question();
        for (GuardrailPolicy policy : inputPolicies(disabledGuardrails)) {
            GuardrailVerdict verdict = policy.check(outgoingQuestion);
            if (verdict instanceof GuardrailVerdict.Block block) {
                ragTrace.addWarning("guardrail:" + policy.name() + ":block");
                log.info("profile_chat input guardrail blocked tenantId={} policy={} reason={}",
                        tenantId, policy.name(), block.reason());
                return blockedOutcome(turn, block.replyText());
            }
            if (verdict instanceof GuardrailVerdict.Rewrite rewrite) {
                ragTrace.addWarning("guardrail:" + policy.name() + ":rewrite");
                outgoingQuestion = rewrite.newText();
            }
        }

        // 1. RAG: retrieve relevant public content. Spec 042 — an explicit strategy
        // (test-mode selector) picks one pipeline generation.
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
        if (!outgoingQuestion.equals(turn.question())) {
            history = replaceLastUserMessage(history, outgoingQuestion);
        }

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
        history = promptAssembler.withTurnReminder(history, disabledGuardrails);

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

        // 5. Output guardrails (C-007).
        completionResult = applyOutputPolicies(completionResult, disabledGuardrails, ragTrace, tenantId);

        return ProfileChatOutcome.answered(retrievedContext, ragMs, systemPrompt, history, completionResult);
    }

    private List<GuardrailPolicy> inputPolicies(Set<String> disabled) {
        List<GuardrailPolicy> policies = new ArrayList<>(3);
        if (!disabled.contains("antiInjection")) policies.add(antiInjection);
        if (!disabled.contains("scope") && !disabled.contains("offTopic")) policies.add(scope);
        if (!disabled.contains("personalData")) policies.add(piiInput);
        return policies;
    }

    private List<GuardrailPolicy> outputPolicies(Set<String> disabled) {
        List<GuardrailPolicy> policies = new ArrayList<>(3);
        if (!disabled.contains("identity")) policies.add(identity);
        if (!disabled.contains("noMarkdown")) policies.add(noMarkdown);
        if (!disabled.contains("personalData")) policies.add(piiOutput);
        return policies;
    }

    private LlmCompletionResult applyOutputPolicies(LlmCompletionResult result, Set<String> disabled,
                                                    RagTrace ragTrace, Long tenantId) {
        LlmResponse response = result.response();
        String content = response.content();
        if (content == null) {
            return result;
        }
        String original = content;
        for (GuardrailPolicy policy : outputPolicies(disabled)) {
            GuardrailVerdict verdict = policy.check(content);
            if (verdict instanceof GuardrailVerdict.Block block) {
                ragTrace.addWarning("guardrail:" + policy.name() + ":block");
                log.info("profile_chat output guardrail blocked tenantId={} policy={} reason={}",
                        tenantId, policy.name(), block.reason());
                content = block.replyText();
                break;
            }
            if (verdict instanceof GuardrailVerdict.Rewrite rewrite) {
                ragTrace.addWarning("guardrail:" + policy.name() + ":rewrite");
                content = rewrite.newText();
            }
        }
        if (content.equals(original)) {
            return result;
        }
        LlmResponse guarded = new LlmResponse(content, response.inputTokens(), response.outputTokens(),
                response.totalTokens(), response.provider(), response.model(), response.latencyMs());
        return new LlmCompletionResult(result.request(), guarded, result.source());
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

    /** Input rewrite: only the outgoing copy of the current question changes. */
    private static List<LlmChatMessage> replaceLastUserMessage(List<LlmChatMessage> history, String newText) {
        for (int i = history.size() - 1; i >= 0; i--) {
            if ("user".equals(history.get(i).role())) {
                List<LlmChatMessage> copy = new ArrayList<>(history);
                copy.set(i, new LlmChatMessage("user", newText));
                return copy;
            }
        }
        return history;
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
