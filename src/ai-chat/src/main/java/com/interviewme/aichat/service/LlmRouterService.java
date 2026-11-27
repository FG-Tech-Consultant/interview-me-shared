package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmClientRegistry;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmErrorClassifier;
import com.interviewme.aichat.resilience.LlmResponseGuard;
import com.interviewme.aichat.testharness.FakeLlmClient;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Service
@Slf4j
public class LlmRouterService {

    private static final String DEFAULT_REQUEST_KIND = "UNSPECIFIED";

    private final LlmClientRegistry registry;
    private final AiProperties aiProperties;
    private final LlmUsageTrackingService usageTrackingService;
    private final ApplicationEventPublisher eventPublisher;

    /** Spec 048 — monotonic counter driving the weighted round-robin pick. */
    private final AtomicLong lbCounter = new AtomicLong();

    /**
     * Global concurrency gate for real LLM calls. The platform proxy wraps a
     * single Claude CLI session and spawns a subprocess per request — left
     * unbounded, a burst (e.g. 50 concurrent chats x ~6 calls each) overwhelms
     * the host and trips upstream rate limits. The gate caps in-flight calls;
     * excess callers queue (fair FIFO) up to a timeout, then fall back to the
     * existing "temporarily unavailable" path. Tune via env without rebuild.
     * (Demo hardening 2026-06-25.)
     */
    private final Semaphore llmGate;
    private final long llmGateTimeoutMs;

    public LlmRouterService(LlmClientRegistry registry,
                            AiProperties aiProperties,
                            LlmUsageTrackingService usageTrackingService,
                            ApplicationEventPublisher eventPublisher,
                            @Value("${interviewme.llm.max-concurrent:8}") int maxConcurrent,
                            @Value("${interviewme.llm.gate-timeout-ms:45000}") long gateTimeoutMs) {
        this.registry = registry;
        this.aiProperties = aiProperties;
        this.usageTrackingService = usageTrackingService;
        this.eventPublisher = eventPublisher;
        this.llmGate = new Semaphore(Math.max(1, maxConcurrent), true);
        this.llmGateTimeoutMs = gateTimeoutMs;
        log.info("LlmRouterService initialized with providers: {} | routing enabled={} candidates={} lb={} failover={} | llm concurrency gate={} timeout={}ms",
            registry.providerNames(), aiProperties.getRouting().isEnabled(),
            aiProperties.getRouting().getProviders(), aiProperties.getRouting().isLoadBalancingEnabled(),
            aiProperties.getRouting().isFailoverEnabled(), maxConcurrent, gateTimeoutMs);
    }

    /**
     * Runs the real provider call under the global concurrency gate. On gate
     * timeout / interruption it throws {@link LlmUnavailableException}, which
     * is TERMINAL — the gate is global across providers, so failing over would
     * only double the wait under load.
     */
    private LlmResponse completeThroughGate(LlmClient client, LlmRequest request) {
        boolean acquired = false;
        try {
            acquired = llmGate.tryAcquire(llmGateTimeoutMs, TimeUnit.MILLISECONDS);
            if (!acquired) {
                log.warn("LLM concurrency gate timeout after {}ms (queued={})",
                    llmGateTimeoutMs, llmGate.getQueueLength());
                throw new LlmUnavailableException("AI service is at capacity, please retry shortly");
            }
            return client.complete(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("AI service wait interrupted", e);
        } finally {
            if (acquired) {
                llmGate.release();
            }
        }
    }

    /**
     * @deprecated Use {@link #completeWithRequest(Long, String, List)} instead to capture the full LLM request for audit logging.
     */
    @Deprecated
    public LlmResponse complete(Long tenantId, String systemPrompt, List<LlmChatMessage> history) {
        return completeWithRequest(tenantId, systemPrompt, history).response();
    }

    /**
     * Sends a chat completion request to the default LLM provider and returns both
     * the request that was sent and the response that was received.
     */
    public LlmCompletionResult completeWithRequest(Long tenantId, String systemPrompt, List<LlmChatMessage> history) {
        return completeWithRequest(tenantId, null, null, systemPrompt, history);
    }

    /**
     * Spec 046 — "provider/model" label for the default LLM (e.g. "openai/claude-sonnet-4").
     * RAG sub-stages (multiQuery, HyDE, rerank, compression) all run on the default
     * provider with no override, so this is the truthful label for their stage events.
     */
    public String defaultProviderLabel() {
        return providerLabel(aiProperties.getDefaultProvider());
    }

    /** Spec 047 — "provider/model" label for a specific provider (e.g. "ollama/qwen2.5:3b"). */
    public String providerLabel(String provider) {
        LlmClient client = registry.get(provider);
        String model = client != null ? client.getModel() : null;
        return (model != null && !model.isBlank()) ? provider + "/" + model : provider;
    }

    /** Spec 047 — is a client wired for this provider? (fall back to default if not). */
    public boolean hasProvider(String provider) {
        return registry.has(provider);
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
     * Other overloads delegate here.
     *
     * <p>Spec 048 — when {@code providerOverride} is null (the main answer path)
     * the request goes through the routing pipeline: optional weighted
     * load-balancing pick plus single-pass failover across the configured
     * candidates (each provider tried at most once — loop-free by construction).
     * Explicit overrides (ollama rerank, test-mode pins) keep the pre-048
     * single-provider semantics so cheap internal calls never fail over to a
     * paid provider.</p>
     */
    public LlmCompletionResult completeWithRequestAudited(Long tenantId, Long userId, String requestKind,
                                                           String providerOverride, String modelOverride,
                                                           String systemPrompt, List<LlmChatMessage> history) {
        if (providerOverride == null) {
            return completeRouted(tenantId, userId, requestKind, modelOverride, systemPrompt, history);
        }

        LlmClient client = registry.get(providerOverride);
        if (client == null) {
            log.warn("Provider {} not available, falling back to default: {}", providerOverride, aiProperties.getDefaultProvider());
            client = registry.get(aiProperties.getDefaultProvider());
        }
        if (client == null) {
            throw new LlmUnavailableException("No LLM client configured for provider: " + providerOverride);
        }
        return invokeWrapped(client, tenantId, userId, requestKind, modelOverride, systemPrompt, history, LlmSource.PLATFORM_PROXY);
    }

    /** Spec 048 — routed main path: LB pick + single-pass failover over candidates. */
    private LlmCompletionResult completeRouted(Long tenantId, Long userId, String requestKind,
                                               String modelOverride, String systemPrompt,
                                               List<LlmChatMessage> history) {
        List<String> candidates = resolveCandidates();
        if (candidates.isEmpty()) {
            throw new LlmUnavailableException("No LLM client configured for provider: " + aiProperties.getDefaultProvider());
        }
        List<String> attemptOrder = orderForAttempt(candidates);
        boolean failover = aiProperties.getRouting().isEnabled()
            && aiProperties.getRouting().isFailoverEnabled()
            && attemptOrder.size() > 1;

        Exception lastError = null;
        String lastProvider = null;
        int attempts = failover ? attemptOrder.size() : 1;
        for (int i = 0; i < attempts; i++) {
            String provider = attemptOrder.get(i);
            LlmClient client = registry.get(provider);
            lastProvider = provider;
            try {
                return invoke(client, tenantId, userId, requestKind, modelOverride, systemPrompt, history, LlmSource.PLATFORM_PROXY);
            } catch (LlmUnavailableException gateOrConfig) {
                // Gate timeout / interrupt: global capacity, not a provider fault — terminal.
                throw gateOrConfig;
            } catch (Exception e) {
                lastError = e;
                LlmErrorCategory category = LlmErrorClassifier.classify(e);
                boolean isLastAttempt = (i == attempts - 1);
                log.error("LLM provider failed provider={} category={} attempt={}/{} willFailover={} error={}",
                    provider, category, i + 1, attempts, !isLastAttempt, e.getMessage());
                publishFailureUnlessSynthetic(provider, client.getModel(), category, e.getMessage(), isLastAttempt);
            }
        }
        log.error("All LLM candidates failed order={} lastProvider={} lastError={}",
            attemptOrder, lastProvider, lastError != null ? lastError.getMessage() : null);
        throw new LlmUnavailableException("AI service temporarily unavailable", lastError);
    }

    /** Candidate provider names, validated against the registry. Routing off → default provider only. */
    private List<String> resolveCandidates() {
        AiProperties.RoutingConfig routing = aiProperties.getRouting();
        List<String> result = new ArrayList<>();
        if (routing.isEnabled() && !routing.getProviders().isEmpty()) {
            for (String name : routing.getProviders()) {
                String trimmed = name == null ? "" : name.trim();
                if (trimmed.isEmpty()) continue;
                if (registry.has(trimmed)) {
                    if (!result.contains(trimmed)) result.add(trimmed);
                } else {
                    log.warn("Routing candidate '{}' has no configured client — skipped", trimmed);
                }
            }
        }
        if (result.isEmpty() && registry.has(aiProperties.getDefaultProvider())) {
            result.add(aiProperties.getDefaultProvider());
        }
        return result;
    }

    /**
     * Attempt order: with LB enabled the first provider is chosen by weighted
     * round-robin (counter modulo total weight mapped into cumulative buckets);
     * the remaining candidates follow in configured order. Without LB the
     * configured order is used as-is.
     */
    private List<String> orderForAttempt(List<String> candidates) {
        AiProperties.RoutingConfig routing = aiProperties.getRouting();
        if (!routing.isEnabled() || !routing.isLoadBalancingEnabled() || candidates.size() < 2) {
            return candidates;
        }
        int[] weights = new int[candidates.size()];
        List<Integer> configured = routing.getWeights();
        int total = 0;
        for (int i = 0; i < candidates.size(); i++) {
            int w = (configured != null && i < configured.size() && configured.get(i) != null && configured.get(i) > 0)
                ? configured.get(i) : 1;
            weights[i] = w;
            total += w;
        }
        long tick = lbCounter.getAndIncrement() % total;
        int picked = 0;
        int cumulative = 0;
        for (int i = 0; i < weights.length; i++) {
            cumulative += weights[i];
            if (tick < cumulative) {
                picked = i;
                break;
            }
        }
        List<String> order = new ArrayList<>(candidates.size());
        order.add(candidates.get(picked));
        for (int i = 0; i < candidates.size(); i++) {
            if (i != picked) order.add(candidates.get(i));
        }
        return order;
    }

    /**
     * Sends a chat completion via the supplied {@code byokClient} (built per-call
     * by the BYOK module) and tags the result with {@link LlmSource#BYOK_USER}.
     * The platform proxy is NOT contacted. Caller is responsible for resolving
     * the user's encrypted config and constructing the client.
     */
    public LlmCompletionResult completeWithByokClient(Long tenantId, LlmClient byokClient,
                                                      String modelOverride,
                                                      String systemPrompt, List<LlmChatMessage> history) {
        return completeWithByokClient(tenantId, null, null, byokClient, modelOverride, systemPrompt, history);
    }

    /**
     * BYOK variant with audit metadata. {@code userId} is required for usage
     * persistence (BYOK calls without a user are a defect — they can't be
     * billed against any budget).
     */
    public LlmCompletionResult completeWithByokClient(Long tenantId, Long userId, String requestKind,
                                                      LlmClient byokClient, String modelOverride,
                                                      String systemPrompt, List<LlmChatMessage> history) {
        return invokeWrapped(byokClient, tenantId, userId, requestKind, modelOverride, systemPrompt, history, LlmSource.BYOK_USER);
    }

    /**
     * Single-provider call preserving pre-048 semantics: any failure is logged,
     * published for alerting, and wrapped into {@link LlmUnavailableException}
     * with the generic user-safe message.
     */
    private LlmCompletionResult invokeWrapped(LlmClient client, Long tenantId, Long userId, String requestKind,
                                              String modelOverride, String systemPrompt, List<LlmChatMessage> history,
                                              LlmSource source) {
        try {
            return invoke(client, tenantId, userId, requestKind, modelOverride, systemPrompt, history, source);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            LlmErrorCategory category = LlmErrorClassifier.classify(e);
            publishFailureUnlessSynthetic(client.getProvider(), client.getModel(), category, e.getMessage(), true);
            throw new LlmUnavailableException("AI service temporarily unavailable", e);
        }
    }

    /**
     * Spec 048 — chaos-harness failures (Spec 037 fake decorator) are synthetic:
     * they must exercise the degradation contract WITHOUT paging the admin, so
     * alert events are suppressed while the fake holder is active.
     */
    private void publishFailureUnlessSynthetic(String provider, String model,
                                               LlmErrorCategory category, String message,
                                               boolean terminal) {
        if (FakeLlmHolder.current() != null) {
            log.debug("FAKE_LLM active — provider failure event suppressed provider={} category={}", provider, category);
            return;
        }
        eventPublisher.publishEvent(LlmProviderFailureEvent.of(provider, model, category, message, terminal));
    }

    /**
     * Raw single call: gate + fake-decorator + usage tracking. Provider failures
     * propagate unwrapped so {@link #completeRouted} can classify and fail over;
     * wrapping happens in {@link #invokeWrapped} for non-routed paths.
     */
    private LlmCompletionResult invoke(LlmClient client, Long tenantId, Long userId, String requestKind,
                                       String modelOverride, String systemPrompt, List<LlmChatMessage> history,
                                       LlmSource source) {
        String effectiveRequestKind = requestKind != null ? requestKind : DEFAULT_REQUEST_KIND;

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

        String effectiveModel = modelOverride != null ? modelOverride : client.getModel();
        log.info("Calling LLM provider={} model={} tenantId={} userId={} kind={} source={}",
            client.getProvider(), effectiveModel, tenantId, userId, effectiveRequestKind, source);

        long start = System.currentTimeMillis();
        try {
            // Spec 037 — chaos-via-flag decorator hook. When the X-Test-Llm-Behavior
            // header populated FakeLlmHolder for this request thread, synthesize the
            // canonical response/error per the selected behavior and bypass the real
            // client. Holder is only ever populated when the global flag
            // app.test.llm-fake.enabled=true (filter is @ConditionalOnProperty).
            // CRITICAL: still go through the surrounding usageTrackingService.track()
            // path on success, so the v1.61.1 readonly-tx regression class stays
            // catchable in CI (acceptance T-023).
            LlmResponse response;
            FakeLlmHolder.Selection fake = FakeLlmHolder.current();
            if (fake != null) {
                log.info("FAKE_LLM decorator active behavior={} provider={} model={}",
                    fake.behavior(), client.getProvider(), effectiveModel);
                response = FakeLlmClient.synthesize(fake.behavior(), fake.slowMs(),
                    client.getProvider(), effectiveModel);
            } else {
                response = completeThroughGate(client, request);
                // Spec 053 — a 2xx can still carry an error ("API Error: ...");
                // throw so it fails over / degrades instead of reaching the user.
                LlmResponseGuard.check(response.content());
            }
            long latency = System.currentTimeMillis() - start;

            log.info("LLM response received provider={} input={} output={} total={} latencyMs={} source={}",
                client.getProvider(), response.inputTokens(), response.outputTokens(),
                response.totalTokens(), latency, source);

            // Canonical 7-arg constructor — preserve provider-reported totalTokens
            // verbatim (don't recompute, since prompt-cache attribution may already
            // be folded into inputTokens by the client adapter).
            LlmResponse enrichedResponse = new LlmResponse(
                    response.content(),
                    response.inputTokens(),
                    response.outputTokens(),
                    response.totalTokens() == 0
                        ? response.inputTokens() + response.outputTokens()
                        : response.totalTokens(),
                    client.getProvider(),
                    effectiveModel,
                    latency
            );

            usageTrackingService.track(tenantId, userId, source, client.getProvider(), effectiveModel,
                effectiveRequestKind, enrichedResponse, latency);

            return new LlmCompletionResult(request, enrichedResponse, source);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            log.error("LLM call failed provider={} latencyMs={} source={} error={}",
                client.getProvider(), latency, source, e.getMessage());
            throw e;
        }
    }

    /**
     * Returns the list of available (configured) LLM provider names.
     */
    public List<String> getAvailableProviders() {
        return registry.providerNames();
    }

    /**
     * Returns the default model name for the given provider, or null if the provider is not available.
     */
    public String getDefaultModel(String provider) {
        LlmClient client = registry.get(provider);
        return client != null ? client.getModel() : null;
    }
}
