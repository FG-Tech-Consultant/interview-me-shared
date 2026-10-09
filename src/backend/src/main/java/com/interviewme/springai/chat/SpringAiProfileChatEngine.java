package com.interviewme.springai.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.StageEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.guardrail.GuardrailCallAdvisor;
import com.interviewme.aichat.springai.guardrail.TurnReminderAdvisor;
import com.interviewme.aichat.springai.memory.ChatMessageMemoryRepository;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfileChatTurn;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spec 053 S-043 — the profile chat on Spring AI: one {@link ChatClient} call per turn,
 * with the pipeline expressed as advisors. Replaces main's {@code ManualProfileChatEngine};
 * {@code ChatService} (billing, session, persistence, degraded fallback, audit) is unchanged.
 *
 * <pre>
 * router.chatClient(provider, model).prompt()
 *       .options(maxTokens, temperature, model)
 *       .messages(new UserMessage(question))
 *       .advisors(memory, guardrail, retrieval, reminder, captor)
 *       .advisors(a -&gt; a.params(LlmAdvisorContext.params(tenant, owner, "PROFILE_CHAT", PLATFORM_PROXY) + per-turn keys))
 *       .call()
 * </pre>
 *
 * Advisor order (lower runs first, i.e. outermost):
 * <ol>
 *   <li>{@code MessageChatMemoryAdvisor} (default chat-memory precedence) over the read-only
 *       {@link ChatMessageMemoryRepository}: prepends the history window; omitted on a
 *       {@code freshContext} turn;</li>
 *   <li>{@link GuardrailCallAdvisor} ({@code -300}): input policies may block the turn
 *       (no retrieval, no model call, no usage row) or rewrite the outgoing question;
 *       output policies run on the answer;</li>
 *   <li>{@link ProfileRagAdvisor} ({@code -200}): {@code RagService} retrieval on the
 *       (possibly rewritten) question, empty-context fallback, system prompt assembly;</li>
 *   <li>{@link TurnReminderAdvisor} ({@code -100}): sandwich reminder on the outgoing last
 *       user turn;</li>
 *   <li>{@link TurnState.Captor} ({@code -1}): records the request the audit shows;</li>
 *   <li>the router's defaults: {@code UsageTrackingAdvisor} (0), {@code FakeLlmAdvisor} (10),
 *       then {@code RoutingChatModel} (gate, routing, failover).</li>
 * </ol>
 *
 * <p>Behaviour is main's, pinned by the shared contract tests: the stored question is never
 * rewritten, the request kind is {@code PROFILE_CHAT} attributed to the profile owner, an
 * LLM outage is returned as a degraded outcome (never thrown), and the outcome carries the
 * exact request that was sent.
 *
 * <p>The user turn is added with {@code .messages(new UserMessage(q))}, not {@code .user(q)}:
 * the latter drops a blank text and would render the text as a template if params were ever
 * added, and a visitor question is arbitrary text.
 */
@Service
@Slf4j
public class SpringAiProfileChatEngine implements ProfileChatEngine {

    /** Provider/model label of a reply produced by a blocking input guardrail. */
    public static final String GUARDRAIL_PROVIDER = "guardrail";

    static final String REQUEST_KIND = "PROFILE_CHAT";
    private static final String GENERIC_FAILURE = "AI service temporarily unavailable";

    private final RagService ragService;
    private final LlmRouterService llmRouter;
    private final TenantSettingsService tenantSettingsService;
    private final ChatMessageRepository messageRepository;
    private final AiProperties aiProperties;
    private final ProfileChatPromptAssembler promptAssembler;
    private final GuardrailCallAdvisor guardrails;
    private final TurnReminderAdvisor turnReminder = new TurnReminderAdvisor();

    public SpringAiProfileChatEngine(RagService ragService,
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
        this.guardrails = GuardrailCallAdvisor.profileChat(promptAssembler.offTopicResponse());
    }

    @Override
    public ProfileChatOutcome answer(ProfileChatTurn turn, RagTrace ragTrace, Consumer<StageEvent> stages) {
        Long tenantId = turn.tenantId();
        Set<String> disabled = turn.disabledGuardrails();
        TurnState state = new TurnState();

        // Tenant AI provider preferences (null = routed path with failover).
        String providerOverride = tenantSettingsService.getAiProvider(tenantId).orElse(null);
        String modelOverride = tenantSettingsService.getAiChatModel(tenantId).orElse(null);
        int maxTokens = aiProperties.getChat().getMaxTokens();
        double temperature = aiProperties.getChat().getTemperature();

        List<Advisor> advisors = new ArrayList<>(5);
        Map<String, Object> params = LlmAdvisorContext.params(tenantId, turn.ownerUserId(), REQUEST_KIND,
                LlmSource.PLATFORM_PROXY);
        if (!turn.freshContext()) {
            // Spec 043 — freshContext (test mode) sends ONLY the question: no memory advisor.
            ChatMessageMemoryRepository memory = new ChatMessageMemoryRepository(messageRepository,
                    () -> aiProperties.getChat().getMaxContextMessages());
            advisors.add(memory.advisor());
            params.put(ChatMemory.CONVERSATION_ID, ChatMessageMemoryRepository.conversationId(turn.sessionId()));
        }
        advisors.add(guardrails);
        advisors.add(new ProfileRagAdvisor(ragService, promptAssembler, turn, ragTrace, state));
        advisors.add(turnReminder);
        advisors.add(new TurnState.Captor(state));
        params.put(GuardrailCallAdvisor.DISABLED, disabled);
        params.put(GuardrailCallAdvisor.LISTENER, guardrailListener(ragTrace, tenantId));
        params.put(LlmAdvisorContext.RAG_OPTIONS, turn.ragOptions());
        String reminder = promptAssembler.turnReminder(disabled);
        if (reminder != null) {
            params.put(TurnReminderAdvisor.REMINDER, reminder);
        }

        ChatClientResponse response;
        try {
            response = llmRouter.chatClient(providerOverride, modelOverride)
                    .prompt()
                    .options(ChatOptions.builder().model(modelOverride).maxTokens(maxTokens)
                            .temperature(temperature).build())
                    .messages(new UserMessage(turn.question()))
                    .advisors(advisors)
                    .advisors(a -> a.params(params))
                    .call()
                    .chatClientResponse();
        } catch (LlmUnavailableException e) {
            return unavailable(state, maxTokens, temperature, turn, e);
        } catch (RuntimeException e) {
            if (state.outgoing() == null) {
                // Failed before the request left the pipeline (history read, prompt
                // assembly): not an LLM outage, so it propagates, as on main.
                throw e;
            }
            log.error("LLM call failed outside the provider path error={}", e.getMessage());
            return unavailable(state, maxTokens, temperature, turn, new LlmUnavailableException(GENERIC_FAILURE, e));
        }

        if (response.context().get(GuardrailCallAdvisor.BLOCKED_BY) != null) {
            return blockedOutcome(turn, LlmMessageMapper.text(response.chatResponse()));
        }
        LlmResponse tracked = (LlmResponse) response.context().get(LlmAdvisorContext.LLM_RESPONSE);
        if (tracked == null) {
            return unavailable(state, maxTokens, temperature, turn, new LlmUnavailableException(GENERIC_FAILURE));
        }

        // Spec 044/046 — the answer latency + "provider/model" as the last stage row.
        if (stages != null) {
            String llmLabel = tracked.model() != null && !tracked.model().isBlank()
                    ? tracked.provider() + "/" + tracked.model()
                    : tracked.provider();
            ragTrace.addStageLatency("llmAnswer", tracked.latencyMs(), llmLabel);
        }

        // The usage row recorded the model's own answer; the visitor gets the guarded one.
        String answer = LlmMessageMapper.text(response.chatResponse());
        LlmResponse guarded = Objects.equals(answer, tracked.content()) ? tracked
                : new LlmResponse(answer, tracked.inputTokens(), tracked.outputTokens(), tracked.totalTokens(),
                        tracked.provider(), tracked.model(), tracked.latencyMs());
        LlmRequest request = sentRequest(state, maxTokens, temperature, turn);
        return ProfileChatOutcome.answered(state.retrievedContext(), state.ragMs(), state.systemPrompt(),
                request.messages(), new LlmCompletionResult(request, guarded, LlmSource.PLATFORM_PROXY));
    }

    private static GuardrailCallAdvisor.Listener guardrailListener(RagTrace ragTrace, Long tenantId) {
        return (policy, action, reason, input) -> {
            ragTrace.addWarning("guardrail:" + policy + ":" + action);
            if ("block".equals(action)) {
                log.info("profile_chat {} guardrail blocked tenantId={} policy={} reason={}",
                        input ? "input" : "output", tenantId, policy, reason);
            }
        };
    }

    /** The request as it left the advisor pipeline (system prompt + history + rewrite + reminder). */
    private static LlmRequest sentRequest(TurnState state, int maxTokens, double temperature, ProfileChatTurn turn) {
        if (state.outgoing() == null) {
            return new LlmRequest(state.systemPrompt(), List.of(), maxTokens, temperature, null, REQUEST_KIND,
                    turn.ownerUserId(), turn.tenantId());
        }
        return LlmMessageMapper.toLlmRequest(state.outgoing(), maxTokens, temperature, REQUEST_KIND,
                turn.ownerUserId(), turn.tenantId());
    }

    private static ProfileChatOutcome unavailable(TurnState state, int maxTokens, double temperature,
                                                  ProfileChatTurn turn, LlmUnavailableException e) {
        return ProfileChatOutcome.unavailable(state.retrievedContext(), state.ragMs(), state.systemPrompt(),
                sentRequest(state, maxTokens, temperature, turn).messages(), e);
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
