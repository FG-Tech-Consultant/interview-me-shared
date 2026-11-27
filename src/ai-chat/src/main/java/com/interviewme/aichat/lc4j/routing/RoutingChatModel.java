package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.ProviderInfo;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmResponseGuard;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Spec 053 L-007 (C4) — the routed, gated, fakeable {@link ChatModel} behind the router facade.
 * Neither framework routes across named providers, so this stays custom; it is main's
 * {@code LlmRouterService.invoke/completeRouted} expressed as a LangChain4j model:
 *
 * <ol>
 *   <li><b>Provider choice</b> — {@link LlmCallContext#providerOverride()} set → that provider only
 *       (missing → default provider), never failover, so cheap internal calls never land on a
 *       paid provider; unset → the routed path: candidates from {@code ai.routing.providers}
 *       (unknown names skipped, default provider when none), optional weighted round-robin for
 *       the first pick, single-pass failover (each candidate at most once).</li>
 *   <li><b>Fake</b> — {@link FakeLlmHolder} populated → the {@link FakeChatModel} answers instead
 *       of the provider model (no gate), and failure events are suppressed.</li>
 *   <li><b>Gate</b> — one fair {@link Semaphore} caps in-flight provider calls across the JVM; a
 *       gate timeout is terminal ({@link LlmUnavailableException}, no failover, no event).</li>
 *   <li><b>Error as content</b> (main v1.93.1) — a provider 2xx whose text is an error
 *       ({@link LlmResponseGuard}: "API Error: ...", "Not logged in", empty) is thrown as
 *       {@code LlmErrorResponseException} right after the gated call, so it is a failure like any
 *       other (category ERROR_IN_BODY, failover, no usage row, degraded reply). The fake is not checked.</li>
 *   <li><b>Failure</b> — {@link Lc4jErrorClassifier} category → {@link LlmProviderFailureEvent}
 *       ({@code terminal} on the last attempt) → next candidate, else
 *       {@link LlmUnavailableException} with the generic user-safe message.</li>
 * </ol>
 * The provider/model that served each attempt is written to the {@link LlmCallContext}, where the
 * usage listener picks it up. The model name in the request (if any) applies to every candidate.
 */
@Slf4j
public class RoutingChatModel implements ChatModel {

    static final String UNAVAILABLE = "AI service temporarily unavailable";

    private final ChatModelRegistry registry;
    private final AiProperties aiProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final ChatModel fakeModel;
    private final Semaphore llmGate;
    private final long llmGateTimeoutMs;
    private final AtomicLong lbCounter = new AtomicLong();

    public RoutingChatModel(ChatModelRegistry registry, AiProperties aiProperties,
                            ApplicationEventPublisher eventPublisher, ChatModel fakeModel,
                            int maxConcurrent, long gateTimeoutMs) {
        this.registry = registry;
        this.aiProperties = aiProperties;
        this.eventPublisher = eventPublisher;
        this.fakeModel = fakeModel;
        this.llmGate = new Semaphore(Math.max(1, maxConcurrent), true);
        this.llmGateTimeoutMs = gateTimeoutMs;
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        LlmCallContext ctx = LlmCallContext.current();
        if (ctx == null) {
            try (LlmCallContext.Scope scope = LlmCallContext.openLike(null, null)) {
                return route(scope.context(), request);
            }
        }
        return route(ctx, request);
    }

    private ChatResponse route(LlmCallContext ctx, ChatRequest request) {
        String override = ctx.providerOverride();
        if (override == null) {
            return chatRouted(ctx, request);
        }
        String provider = override;
        if (!registry.has(provider)) {
            log.warn("Provider {} not available, falling back to default: {}", override, aiProperties.getDefaultProvider());
            provider = aiProperties.getDefaultProvider();
        }
        if (!registry.has(provider)) {
            throw new LlmUnavailableException("No LLM client configured for provider: " + override);
        }
        ChatModel model = registry.get(provider);
        return chatSingle(ctx, provider, registry.info(provider).model(), model, isOpenAi(model), request);
    }

    /**
     * One provider, no failover (provider override, BYOK): any failure is classified, published
     * as a terminal event (unless fake) and wrapped into {@link LlmUnavailableException}.
     *
     * @param configuredModel the provider's configured model (event label; used when the request names none)
     */
    public ChatResponse chatSingle(LlmCallContext ctx, String provider, String configuredModel, ChatModel model,
                                   boolean openAiCompatible, ChatRequest request) {
        try {
            return attempt(ctx, provider, configuredModel, model, openAiCompatible, request);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            LlmErrorCategory category = Lc4jErrorClassifier.classify(e);
            publishFailureUnlessSynthetic(provider, configuredModel, category, e.getMessage(), true);
            throw new LlmUnavailableException(UNAVAILABLE, e);
        }
    }

    private ChatResponse chatRouted(LlmCallContext ctx, ChatRequest request) {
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
            ChatModel model = registry.get(provider);
            String configuredModel = registry.info(provider).model();
            lastProvider = provider;
            try {
                return attempt(ctx, provider, configuredModel, model, isOpenAi(model), request);
            } catch (LlmUnavailableException gateOrConfig) {
                // Gate timeout / interrupt: global capacity, not a provider fault — terminal.
                throw gateOrConfig;
            } catch (Exception e) {
                lastError = e;
                LlmErrorCategory category = Lc4jErrorClassifier.classify(e);
                boolean isLastAttempt = (i == attempts - 1);
                log.error("LLM provider failed provider={} category={} attempt={}/{} willFailover={} error={}",
                        provider, category, i + 1, attempts, !isLastAttempt, e.getMessage());
                publishFailureUnlessSynthetic(provider, configuredModel, category, e.getMessage(), isLastAttempt);
            }
        }
        log.error("All LLM candidates failed order={} lastProvider={} lastError={}",
                attemptOrder, lastProvider, lastError != null ? lastError.getMessage() : null);
        throw new LlmUnavailableException(UNAVAILABLE, lastError);
    }

    /** One attempt: record the serving provider, then the fake (no gate) or the gated provider call. */
    private ChatResponse attempt(LlmCallContext ctx, String provider, String configuredModel, ChatModel model,
                                 boolean openAiCompatible, ChatRequest request) {
        String effectiveModel = request.modelName() != null ? request.modelName() : configuredModel;
        FakeLlmHolder.Selection fake = FakeLlmHolder.current();
        ctx.beginAttempt(provider, effectiveModel, fake == null && openAiCompatible, request);
        log.info("Calling LLM provider={} model={} tenantId={} userId={} kind={} source={}",
                provider, effectiveModel, ctx.tenantId(), ctx.userId(), ctx.requestKind(), ctx.source());
        long start = System.currentTimeMillis();
        try {
            if (fake != null) {
                // Spec 037 — chaos-via-flag: the fake answers in place of the real model. It carries
                // the usage listener, so a synthetic success still goes through track() (T-023).
                log.info("FAKE_LLM decorator active behavior={} provider={} model={}",
                        fake.behavior(), provider, effectiveModel);
                return fakeModel.chat(request.modelName() != null ? request
                        : request.toBuilder().modelName(effectiveModel).build());
            }
            ChatResponse response = throughGate(model, request);
            // main v1.93.1 — a 2xx can still carry an error ("API Error: ..."); throw so it fails
            // over / degrades instead of reaching the user (the usage listener skipped the row).
            LlmResponseGuard.check(response.aiMessage() == null ? null : response.aiMessage().text());
            return response;
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("LLM call failed provider={} latencyMs={} source={} error={}",
                    provider, System.currentTimeMillis() - start, ctx.source(), e.getMessage());
            throw e;
        }
    }

    private ChatResponse throughGate(ChatModel model, ChatRequest request) {
        boolean acquired = false;
        try {
            acquired = llmGate.tryAcquire(llmGateTimeoutMs, TimeUnit.MILLISECONDS);
            if (!acquired) {
                log.warn("LLM concurrency gate timeout after {}ms (queued={})",
                        llmGateTimeoutMs, llmGate.getQueueLength());
                throw new LlmUnavailableException("AI service is at capacity, please retry shortly");
            }
            return model.chat(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("AI service wait interrupted", e);
        } finally {
            if (acquired) {
                llmGate.release();
            }
        }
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
     * Attempt order: with LB enabled the first provider is chosen by weighted round-robin
     * (counter modulo total weight mapped into cumulative buckets); the remaining candidates
     * follow in configured order. Without LB the configured order is used as-is.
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
     * Spec 048 — chaos-harness failures (Spec 037 fake) are synthetic: they must exercise the
     * degradation contract WITHOUT paging the admin, so alert events are suppressed while the
     * fake holder is active.
     */
    private void publishFailureUnlessSynthetic(String provider, String model, LlmErrorCategory category,
                                               String message, boolean terminal) {
        if (FakeLlmHolder.current() != null) {
            log.debug("FAKE_LLM active — provider failure event suppressed provider={} category={}", provider, category);
            return;
        }
        eventPublisher.publishEvent(LlmProviderFailureEvent.of(provider, model, category, message, terminal));
    }

    private static boolean isOpenAi(ChatModel model) {
        return model.provider() == ModelProvider.OPEN_AI;
    }
}
