package com.interviewme.aichat.service;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.springai.byok.ByokChatModel;
import com.interviewme.aichat.springai.byok.ByokChatModelFactory;
import com.interviewme.aichat.springai.byok.ByokModelCache;
import com.interviewme.aichat.springai.fake.FakeLlmAdvisor;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.model.ProviderInfo;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.aichat.springai.routing.RoutingChatModel;
import com.interviewme.aichat.springai.telemetry.UsageTrackingAdvisor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The single entry point for platform LLM calls.
 *
 * <p>Spec 053 S-009 — on {@code impl/spring-ai} this is a facade over Spring AI. Every call
 * goes through a {@link ChatClient} built on {@link RoutingChatModel} (gate, weighted
 * round-robin, single-pass failover, failure events) with two default advisors:
 * {@link UsageTrackingAdvisor} (order 0, one {@code llm_usage_event} row per success) and
 * {@link FakeLlmAdvisor} (order 10, the Spec 037 chaos harness). The public methods keep
 * main's signatures and semantics; the request that was sent is the {@link LlmRequest} this
 * class builds, mapped to a {@code Prompt} by {@link LlmMessageMapper}.
 *
 * <p>Branch-only accessors {@link #chatClient(String, String)} and {@link #chatClientBuilder()}
 * hand the same routed, tracked, fakeable client to framework-native callers (RAG side-calls,
 * structured output). The public API is frozen after S-WP-FOUND.
 */
@Service
@Slf4j
public class LlmRouterService {

    private static final String GENERIC_FAILURE = "AI service temporarily unavailable";

    private final ChatModelRegistry registry;
    private final AiProperties aiProperties;
    private final RoutingChatModel routing;
    private final UsageTrackingAdvisor usageAdvisor;
    private final ChatClient routedClient;
    private final Map<String, ChatClient> pinnedClients = new ConcurrentHashMap<>();
    private final ByokModelCache byokModels = new ByokModelCache(new ByokChatModelFactory());

    public LlmRouterService(ChatModelRegistry registry,
                            AiProperties aiProperties,
                            LlmUsageTrackingService usageTrackingService,
                            ApplicationEventPublisher eventPublisher,
                            @Value("${interviewme.llm.max-concurrent:8}") int maxConcurrent,
                            @Value("${interviewme.llm.gate-timeout-ms:45000}") long gateTimeoutMs) {
        this.registry = registry;
        this.aiProperties = aiProperties;
        this.routing = new RoutingChatModel(registry, aiProperties, eventPublisher, maxConcurrent, gateTimeoutMs);
        this.usageAdvisor = new UsageTrackingAdvisor(usageTrackingService);
        this.routedClient = builderFor(routing).build();
        log.info("LlmRouterService (Spring AI) initialized with providers: {} | routing enabled={} candidates={} lb={} failover={} | llm concurrency gate={} timeout={}ms",
            registry.providerNames(), aiProperties.getRouting().isEnabled(),
            aiProperties.getRouting().getProviders(), aiProperties.getRouting().isLoadBalancingEnabled(),
            aiProperties.getRouting().isFailoverEnabled(), maxConcurrent, gateTimeoutMs);
    }

    // ── public API (frozen; same signatures and semantics as main) ───────────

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
        return completeWithRequestAudited(tenantId, null, null, providerOverride, modelOverride,
            systemPrompt, history);
    }

    /**
     * Wave 39 — full-control variant exposing audit metadata (userId, requestKind).
     *
     * <p>Spec 048 — {@code providerOverride == null} is the routed main path (optional
     * weighted load balancing + single-pass failover). An explicit override keeps
     * single-provider semantics (falls back to the default provider when the override has no
     * model, never fails over), so cheap internal calls never fail over to a paid provider.
     */
    public LlmCompletionResult completeWithRequestAudited(Long tenantId, Long userId, String requestKind,
                                                          String providerOverride, String modelOverride,
                                                          String systemPrompt, List<LlmChatMessage> history) {
        ChatClient client = providerOverride == null ? routedClient : pinnedClient(providerOverride);
        return invoke(client, tenantId, userId, requestKind, modelOverride, systemPrompt, history,
            LlmSource.PLATFORM_PROXY);
    }

    /**
     * Spec 053 C-006 — BYOK call. The model for {@code spec} comes from a bounded cache keyed
     * by {@code configHash} (never a Spring bean), and the call runs through the same gate,
     * fake-LLM advisor and usage tracking as platform calls, tagged
     * {@link LlmSource#BYOK_USER}. The platform proxy is not contacted, there is no failover,
     * and the model is pinned to {@code spec.model()}.
     */
    public LlmCompletionResult completeWithByokModel(Long tenantId, Long userId, String requestKind,
                                                     ByokModelSpec spec,
                                                     String systemPrompt, List<LlmChatMessage> history) {
        ByokChatModel model = byokModels.get(spec);
        ChatClient client = builderFor(routing.byok(model.provider(), model.model(), model.chatModel())).build();
        return invoke(client, tenantId, userId, requestKind, spec.model(), systemPrompt, history, LlmSource.BYOK_USER);
    }

    /**
     * Spec 046 — "provider/model" label for the default LLM (e.g. "openai/claude-sonnet-4").
     * RAG sub-stages all run on the default provider with no override, so this is the
     * truthful label for their stage events.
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
        ProviderInfo info = registry.info(provider);
        return info != null ? info.model() : null;
    }

    // ── branch-only accessors (Spring AI) ─────────────────────────────────────

    /**
     * A routed {@link ChatClient} with the default advisors (usage tracking, fake harness).
     * {@code provider == null} is the routed path with failover; a provider pins the call to
     * it (no failover). {@code model} becomes the default model option when non-null.
     * Callers attribute usage with {@code .advisors(a -> a.params(LlmAdvisorContext.params(..)))}.
     */
    public ChatClient chatClient(String provider, String model) {
        ChatClient base = provider == null ? routedClient : pinnedClient(provider);
        if (model == null) {
            return base;
        }
        return base.mutate().defaultOptions(ChatOptions.builder().model(model).build()).build();
    }

    /** A builder for the routed {@link ChatClient}, with the default advisors already set. */
    public ChatClient.Builder chatClientBuilder() {
        return builderFor(routing);
    }

    // ── internals ─────────────────────────────────────────────────────────────

    private ChatClient pinnedClient(String provider) {
        return pinnedClients.computeIfAbsent(provider, p -> builderFor(routing.pinned(p)).build());
    }

    private ChatClient.Builder builderFor(RoutingChatModel model) {
        return ChatClient.builder(model).defaultAdvisors(usageAdvisor, new FakeLlmAdvisor(model));
    }

    private LlmCompletionResult invoke(ChatClient client, Long tenantId, Long userId, String requestKind,
                                       String modelOverride, String systemPrompt, List<LlmChatMessage> history,
                                       LlmSource source) {
        String effectiveRequestKind = requestKind != null ? requestKind : LlmAdvisorContext.DEFAULT_REQUEST_KIND;
        LlmRequest request = new LlmRequest(
                systemPrompt,
                history,
                aiProperties.getChat().getMaxTokens(),
                aiProperties.getChat().getTemperature(),
                modelOverride,
                effectiveRequestKind,
                userId,
                tenantId
        );
        log.info("Calling LLM tenantId={} userId={} kind={} source={} modelOverride={}",
            tenantId, userId, effectiveRequestKind, source, modelOverride);

        ChatClientResponse response;
        try {
            response = client.prompt(LlmMessageMapper.toPrompt(request))
                .advisors(a -> a.params(LlmAdvisorContext.params(tenantId, userId, effectiveRequestKind, source)))
                .call()
                .chatClientResponse();
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("LLM call failed outside the provider path source={} error={}", source, e.getMessage());
            throw new LlmUnavailableException(GENERIC_FAILURE, e);
        }
        LlmResponse tracked = (LlmResponse) response.context().get(LlmAdvisorContext.LLM_RESPONSE);
        if (tracked == null) {
            throw new LlmUnavailableException(GENERIC_FAILURE);
        }
        return LlmMessageMapper.toCompletionResult(request, tracked, source);
    }
}
