package com.interviewme.aichat.service;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.byok.ByokChatModelFactory;
import com.interviewme.aichat.lc4j.byok.ByokModelCache;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.lc4j.routing.RoutingChatModel;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.lc4j.telemetry.TokenUsageAdapter;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The single LLM entry point (every caller, {@code TenantSettingsService} and the resilience
 * validator key on this class name).
 *
 * <p>Spec 053 L-009 — on the LangChain4j branch it is a thin facade over
 * {@link RoutingChatModel} (routing, failover, gate, fake) whose provider models carry the
 * {@link UsageTrackingChatModelListener} (usage rows). The facade only builds the audit
 * {@link LlmRequest}, opens the {@link LlmCallContext} attribution scope and maps the result back
 * via {@link LlmMessageMapper}. Public API and semantics are main's; {@link #chatModel} is the
 * branch-only accessor for AiServices users.
 */
@Service
@Slf4j
public class LlmRouterService {

    private final ChatModelRegistry registry;
    private final AiProperties aiProperties;
    private final RoutingChatModel routing;
    private final ByokModelCache byokModels;

    @Autowired
    public LlmRouterService(ChatModelRegistry registry,
                            AiProperties aiProperties,
                            UsageTrackingChatModelListener usageListener,
                            ApplicationEventPublisher eventPublisher,
                            ByokModelCache byokModels,
                            @Value("${interviewme.llm.max-concurrent:8}") int maxConcurrent,
                            @Value("${interviewme.llm.gate-timeout-ms:45000}") long gateTimeoutMs) {
        this(registry, aiProperties, byokModels, new RoutingChatModel(registry, aiProperties, eventPublisher,
                new FakeChatModel(List.of(usageListener)), maxConcurrent, gateTimeoutMs));
        log.info("LlmRouterService initialized with providers: {} | routing enabled={} candidates={} lb={} failover={} | llm concurrency gate={} timeout={}ms",
                registry.providerNames(), aiProperties.getRouting().isEnabled(),
                aiProperties.getRouting().getProviders(), aiProperties.getRouting().isLoadBalancingEnabled(),
                aiProperties.getRouting().isFailoverEnabled(), maxConcurrent, gateTimeoutMs);
    }

    /** Wiring seam for tests and fixtures: a facade over an already-built routing model. */
    public LlmRouterService(ChatModelRegistry registry, AiProperties aiProperties, ByokModelCache byokModels,
                            RoutingChatModel routing) {
        this.registry = registry;
        this.aiProperties = aiProperties;
        this.byokModels = byokModels;
        this.routing = routing;
    }

    /**
     * Sends a chat completion request to the default LLM provider and returns both
     * the request that was sent and the response that was received.
     */
    public LlmCompletionResult completeWithRequest(Long tenantId, String systemPrompt, List<LlmChatMessage> history) {
        return completeWithRequest(tenantId, null, null, systemPrompt, history);
    }

    /**
     * Sends a chat completion request to the specified LLM provider (or default if null)
     * with an optional model override, and returns both the request and response.
     */
    public LlmCompletionResult completeWithRequest(Long tenantId, String providerOverride, String modelOverride,
                                                   String systemPrompt, List<LlmChatMessage> history) {
        return completeWithRequestAudited(tenantId, null, null, providerOverride, modelOverride, systemPrompt, history);
    }

    /**
     * Wave 39 — full-control variant exposing audit metadata (userId, requestKind).
     *
     * <p>Spec 048 — {@code providerOverride == null} (the main answer path) goes through the
     * routing pipeline (weighted LB pick + single-pass failover). An explicit override keeps the
     * single-provider semantics (missing provider → default provider, never failover).
     */
    public LlmCompletionResult completeWithRequestAudited(Long tenantId, Long userId, String requestKind,
                                                          String providerOverride, String modelOverride,
                                                          String systemPrompt, List<LlmChatMessage> history) {
        LlmRequest request = auditRequest(tenantId, userId, requestKind, modelOverride, systemPrompt, history);
        try (LlmCallContext.Scope scope = LlmCallContext.open(tenantId, userId, request.requestKind(),
                LlmSource.PLATFORM_PROXY, providerOverride)) {
            ChatRequest chatRequest = LlmMessageMapper.toChatRequest(request);
            ChatResponse response = routing.chat(chatRequest);
            return new LlmCompletionResult(request, result(scope.context(), chatRequest, response),
                    LlmSource.PLATFORM_PROXY);
        }
    }

    /**
     * Spec 053 C-006 — BYOK call: the user's own provider (model from {@link ByokModelCache},
     * never a Spring bean), through the same gate, fake decorator and usage tracking as platform
     * calls, tagged {@link LlmSource#BYOK_USER}. The platform proxy is not contacted, there is no
     * failover, and the model is pinned to {@code spec.model()}.
     */
    public LlmCompletionResult completeWithByokModel(Long tenantId, Long userId, String requestKind,
                                                     ByokModelSpec spec,
                                                     String systemPrompt, List<LlmChatMessage> history) {
        LlmRequest request = auditRequest(tenantId, userId, requestKind, spec.model(), systemPrompt, history);
        String provider = ByokChatModelFactory.providerLabel(spec);
        try (LlmCallContext.Scope scope = LlmCallContext.open(tenantId, userId, request.requestKind(),
                LlmSource.BYOK_USER, provider)) {
            ChatModel model = byokModels.get(spec);
            ChatRequest chatRequest = LlmMessageMapper.toChatRequest(request);
            ChatResponse response = routing.chatSingle(scope.context(), provider, spec.model(), model, false, chatRequest);
            return new LlmCompletionResult(request, result(scope.context(), chatRequest, response), LlmSource.BYOK_USER);
        }
    }

    /**
     * Spec 053 L-009 — branch-only accessor for framework callers (AiServices, RAG transformers).
     * The returned model is routed, gated, usage-tracked and fakeable exactly like
     * {@link #completeWithRequestAudited}: {@code provider == null} = routed path with failover,
     * otherwise that provider (missing → default, no failover); {@code model} applies when the
     * request names none; {@code ai.chat.max-tokens} / {@code temperature} are the defaults.
     *
     * <p>Attribution (tenant, user, request kind) comes from the caller's open
     * {@link LlmCallContext} scope ({@code LlmCallContext.open(..)}); without one the call is
     * routed but writes no usage row. Failures surface as {@code LlmUnavailableException}.
     */
    public ChatModel chatModel(String provider, String model) {
        ChatRequestParameters defaults = ChatRequestParameters.builder()
                .modelName(model)
                .maxOutputTokens(aiProperties.getChat().getMaxTokens())
                .temperature(aiProperties.getChat().getTemperature())
                .build();
        return new ChatModel() {
            @Override
            public ChatRequestParameters defaultRequestParameters() {
                return defaults;
            }

            @Override
            public ChatResponse doChat(ChatRequest request) {
                LlmCallContext outer = LlmCallContext.current();
                try (LlmCallContext.Scope scope = LlmCallContext.openLike(outer, provider)) {
                    ChatResponse response = routing.chat(request);
                    if (outer != null) {
                        outer.adoptServed(scope.context());
                    }
                    return response;
                }
            }
        };
    }

    /**
     * Spec 046 — "provider/model" label for the default LLM (e.g. "openai/claude-sonnet-4").
     * RAG sub-stages all run on the default provider with no override.
     */
    public String defaultProviderLabel() {
        return providerLabel(aiProperties.getDefaultProvider());
    }

    /** Spec 047 — "provider/model" label for a specific provider (e.g. "ollama/qwen2.5:3b"). */
    public String providerLabel(String provider) {
        String model = getDefaultModel(provider);
        return (model != null && !model.isBlank()) ? provider + "/" + model : provider;
    }

    /** Spec 047 — is a model wired for this provider? (fall back to default if not). */
    public boolean hasProvider(String provider) {
        return registry.has(provider);
    }

    /** Returns the list of available (configured) LLM provider names. */
    public List<String> getAvailableProviders() {
        return registry.providerNames();
    }

    /** Returns the default model name for the given provider, or null if the provider is not available. */
    public String getDefaultModel(String provider) {
        ChatModelRegistry.ProviderInfo info = registry.info(provider);
        return info != null ? info.model() : null;
    }

    private LlmRequest auditRequest(Long tenantId, Long userId, String requestKind, String modelOverride,
                                    String systemPrompt, List<LlmChatMessage> history) {
        return new LlmRequest(systemPrompt, history,
                aiProperties.getChat().getMaxTokens(), aiProperties.getChat().getTemperature(),
                modelOverride, requestKind != null ? requestKind : LlmCallContext.DEFAULT_REQUEST_KIND,
                userId, tenantId);
    }

    /** The tracked response (set by the usage listener), or the same mapping if no listener ran. */
    private static LlmResponse result(LlmCallContext ctx, ChatRequest chatRequest, ChatResponse response) {
        if (ctx.response() != null) {
            return ctx.response();
        }
        long latency = ctx.attemptStartMillis() > 0 ? System.currentTimeMillis() - ctx.attemptStartMillis() : 0L;
        return TokenUsageAdapter.toLlmResponse(response, ctx.sentRequest() != null ? ctx.sentRequest() : chatRequest,
                ctx.openAiCompatible(), ctx.servedProvider(), ctx.servedModel(), latency);
    }
}
