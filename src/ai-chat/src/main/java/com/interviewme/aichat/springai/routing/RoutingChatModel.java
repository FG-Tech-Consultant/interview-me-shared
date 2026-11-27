package com.interviewme.aichat.springai.routing;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmResponseGuard;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.aichat.springai.model.ProviderInfo;
import com.interviewme.aichat.springai.model.ProviderKind;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Spec 053 S-007 (C4) — the platform's routing, as a Spring AI {@link ChatModel}. Same
 * algorithm as main's {@code LlmRouterService.completeRouted / invokeWrapped}:
 *
 * <ol>
 *   <li><b>Gate</b> — a global fair {@link Semaphore} ({@code interviewme.llm.max-concurrent},
 *       default 8; {@code interviewme.llm.gate-timeout-ms}, default 45 s). A gate timeout is
 *       terminal ({@link LlmUnavailableException}, no failover, no alert event): the gate is
 *       global, so failing over would only double the wait.</li>
 *   <li><b>Candidates</b> — {@code ai.routing.providers} validated against the registry,
 *       else the default provider; the first is picked by weighted round-robin when load
 *       balancing is on.</li>
 *   <li><b>Failover</b> — single pass: each candidate is tried at most once, and only on the
 *       routed path. Every failure is classified ({@link SpringAiErrorClassifier}) and
 *       published as an {@link LlmProviderFailureEvent} ({@code terminal} on the last attempt),
 *       except while the chaos harness is active.</li>
 *   <li><b>Pinned</b> ({@link #pinned}) — an explicit provider override (rerank on ollama,
 *       test-mode pins): one attempt, falling back to the default provider when the override
 *       has no model, never failing over. <b>BYOK</b> ({@link #byok}) — one attempt on the
 *       user's model.</li>
 * </ol>
 *
 * <p>Spring AI's retry is off on every model ({@code NoRetry}); this class is the only
 * place that decides "try another provider". The served provider and model are stamped on
 * the response metadata ({@link LlmAdvisorContext#META_PROVIDER} etc.) for the usage advisor.
 * Every real provider answer passes {@code LlmResponseGuard} first (main v1.93.1): an error
 * relayed as 2xx content counts as a provider failure ({@code ERROR_IN_BODY}).
 *
 * <p>Instances for different targets share one gate and one round-robin counter.
 */
@Slf4j
public class RoutingChatModel implements ChatModel {

    private static final String GENERIC_FAILURE = "AI service temporarily unavailable";

    /** Routing target of one instance. */
    private sealed interface Target permits Routed, Pinned, Byok {
    }

    private record Routed() implements Target {
    }

    private record Pinned(String provider) implements Target {
    }

    private record Byok(String provider, String model, ChatModel delegate) implements Target {
    }

    /** State shared by every target: the gate and the round-robin counter. */
    private record Shared(ChatModelRegistry registry, AiProperties aiProperties, ApplicationEventPublisher events,
                          Semaphore gate, long gateTimeoutMs, AtomicLong lbCounter) {
    }

    /** What a call would be served by: used by the fake advisor to label synthetic responses. */
    public record Resolved(String provider, String defaultModel) {
    }

    private final Shared shared;
    private final Target target;

    public RoutingChatModel(ChatModelRegistry registry, AiProperties aiProperties, ApplicationEventPublisher events,
                            int maxConcurrent, long gateTimeoutMs) {
        this(new Shared(registry, aiProperties, events, new Semaphore(Math.max(1, maxConcurrent), true),
                gateTimeoutMs, new AtomicLong()), new Routed());
    }

    private RoutingChatModel(Shared shared, Target target) {
        this.shared = shared;
        this.target = target;
    }

    /** Same gate and counter, pinned to {@code provider} (no failover). */
    public RoutingChatModel pinned(String provider) {
        return new RoutingChatModel(shared, new Pinned(provider));
    }

    /** Same gate and counter, calling a BYOK model built for one user (no failover). */
    public RoutingChatModel byok(String provider, String model, ChatModel delegate) {
        return new RoutingChatModel(shared, new Byok(provider, model, delegate));
    }

    public boolean isRouted() {
        return target instanceof Routed;
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return ChatOptions.builder().build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        return switch (target) {
            case Routed r -> callRouted(prompt);
            case Pinned p -> callSingle(resolvePinned(p.provider()), prompt);
            case Byok b -> callSingle(new Attempt(b.provider(), b.model(), b.delegate(), false), prompt);
        };
    }

    /**
     * The provider (and its default model) the next call would go to first. For the routed
     * target this advances the round-robin counter exactly as a real call does, which keeps
     * the chaos harness's provider labels identical to main's.
     */
    public Resolved resolveForFake() {
        return switch (target) {
            case Routed r -> {
                List<String> order = orderForAttempt(resolveCandidates());
                if (order.isEmpty()) {
                    throw new LlmUnavailableException("No LLM client configured for provider: "
                            + shared.aiProperties().getDefaultProvider());
                }
                ProviderInfo info = shared.registry().info(order.get(0));
                yield new Resolved(order.get(0), info.model());
            }
            case Pinned p -> {
                Attempt a = resolvePinned(p.provider());
                yield new Resolved(a.provider(), a.defaultModel());
            }
            case Byok b -> new Resolved(b.provider(), b.model());
        };
    }

    // ── routed path ──────────────────────────────────────────────────────────

    private ChatResponse callRouted(Prompt prompt) {
        List<String> candidates = resolveCandidates();
        if (candidates.isEmpty()) {
            throw new LlmUnavailableException("No LLM client configured for provider: "
                    + shared.aiProperties().getDefaultProvider());
        }
        List<String> attemptOrder = orderForAttempt(candidates);
        AiProperties.RoutingConfig routing = shared.aiProperties().getRouting();
        boolean failover = routing.isEnabled() && routing.isFailoverEnabled() && attemptOrder.size() > 1;

        Exception lastError = null;
        String lastProvider = null;
        int attempts = failover ? attemptOrder.size() : 1;
        for (int i = 0; i < attempts; i++) {
            Attempt attempt = attemptFor(attemptOrder.get(i));
            lastProvider = attempt.provider();
            try {
                return callThroughGate(attempt, prompt);
            } catch (LlmUnavailableException gateOrConfig) {
                // Gate timeout / interrupt: global capacity, not a provider fault — terminal.
                throw gateOrConfig;
            } catch (Exception e) {
                lastError = e;
                LlmErrorCategory category = SpringAiErrorClassifier.classify(e);
                boolean isLastAttempt = (i == attempts - 1);
                log.error("LLM provider failed provider={} category={} attempt={}/{} willFailover={} error={}",
                        attempt.provider(), category, i + 1, attempts, !isLastAttempt, e.getMessage());
                publishFailureUnlessSynthetic(attempt.provider(), attempt.defaultModel(), category, e.getMessage(),
                        isLastAttempt);
            }
        }
        log.error("All LLM candidates failed order={} lastProvider={} lastError={}",
                attemptOrder, lastProvider, lastError != null ? lastError.getMessage() : null);
        throw new LlmUnavailableException(GENERIC_FAILURE, lastError);
    }

    /** Candidate provider names, validated against the registry. Routing off → default provider only. */
    private List<String> resolveCandidates() {
        AiProperties.RoutingConfig routing = shared.aiProperties().getRouting();
        ChatModelRegistry registry = shared.registry();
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
        String defaultProvider = shared.aiProperties().getDefaultProvider();
        if (result.isEmpty() && registry.has(defaultProvider)) {
            result.add(defaultProvider);
        }
        return result;
    }

    /**
     * Attempt order: with load balancing on, the first provider is chosen by weighted
     * round-robin (counter modulo total weight mapped into cumulative buckets) and the rest
     * follow in configured order. Without it the configured order is used as-is.
     */
    private List<String> orderForAttempt(List<String> candidates) {
        AiProperties.RoutingConfig routing = shared.aiProperties().getRouting();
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
        long tick = shared.lbCounter().getAndIncrement() % total;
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

    // ── single-attempt paths (pinned, BYOK) ──────────────────────────────────

    private Attempt resolvePinned(String provider) {
        String name = provider;
        if (!shared.registry().has(name)) {
            log.warn("Provider {} not available, falling back to default: {}", provider,
                    shared.aiProperties().getDefaultProvider());
            name = shared.aiProperties().getDefaultProvider();
        }
        if (!shared.registry().has(name)) {
            throw new LlmUnavailableException("No LLM client configured for provider: " + provider);
        }
        return attemptFor(name);
    }

    /** Pre-048 single-provider semantics: any failure is classified, published and wrapped. */
    private ChatResponse callSingle(Attempt attempt, Prompt prompt) {
        try {
            return callThroughGate(attempt, prompt);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            LlmErrorCategory category = SpringAiErrorClassifier.classify(e);
            log.error("LLM call failed provider={} category={} error={}", attempt.provider(), category, e.getMessage());
            publishFailureUnlessSynthetic(attempt.provider(), attempt.defaultModel(), category, e.getMessage(), true);
            throw new LlmUnavailableException(GENERIC_FAILURE, e);
        }
    }

    // ── one provider call ────────────────────────────────────────────────────

    private record Attempt(String provider, String defaultModel, ChatModel delegate, boolean normaliseUsage) {
    }

    private Attempt attemptFor(String provider) {
        ProviderInfo info = shared.registry().info(provider);
        return new Attempt(provider, info.model(), shared.registry().get(provider),
                info.kind() == ProviderKind.OPENAI_COMPATIBLE);
    }

    /**
     * Runs the provider call under the global gate and stamps the served provider/model on
     * the response. A response without a generation is a provider failure (main's clients
     * failed the same way when {@code choices} was missing).
     */
    private ChatResponse callThroughGate(Attempt attempt, Prompt prompt) {
        String model = effectiveModel(prompt, attempt.defaultModel());
        log.info("Calling LLM provider={} model={}", attempt.provider(), model);
        Semaphore gate = shared.gate();
        boolean acquired = false;
        ChatResponse response;
        try {
            acquired = gate.tryAcquire(shared.gateTimeoutMs(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                log.warn("LLM concurrency gate timeout after {}ms (queued={})",
                        shared.gateTimeoutMs(), gate.getQueueLength());
                throw new LlmUnavailableException("AI service is at capacity, please retry shortly");
            }
            response = attempt.delegate().call(prompt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("AI service wait interrupted", e);
        } finally {
            if (acquired) {
                gate.release();
            }
        }
        if (response == null || response.getResult() == null) {
            throw new IllegalStateException("LLM provider returned no generation");
        }
        // main v1.93.1 — a 2xx can still carry an error ("API Error: ..."): throw so the
        // routed path fails over and the single-attempt paths degrade, as main's router does.
        // Synthetic (chaos) responses never reach this point: FakeLlmAdvisor short-circuits.
        LlmResponseGuard.check(response.getResult().getOutput() != null
                ? response.getResult().getOutput().getText() : null);
        return stamp(response, attempt.provider(), model, attempt.normaliseUsage());
    }

    /** Copies the response with the served provider/model (and the usage-normalisation flag) in its metadata. */
    public static ChatResponse stamp(ChatResponse response, String provider, String model, boolean normaliseUsage) {
        ChatResponse.Builder b = ChatResponse.builder().from(response);
        if (provider != null) b.metadata(LlmAdvisorContext.META_PROVIDER, provider);
        if (model != null) b.metadata(LlmAdvisorContext.META_MODEL, model);
        b.metadata(LlmAdvisorContext.META_NORMALISE_USAGE, normaliseUsage);
        return b.build();
    }

    static String effectiveModel(Prompt prompt, String defaultModel) {
        ChatOptions o = prompt.getOptions();
        return o != null && o.getModel() != null ? o.getModel() : defaultModel;
    }

    /**
     * Spec 048 — chaos-harness failures are synthetic: they must exercise the degradation
     * contract WITHOUT paging the admin, so alert events are suppressed while the fake
     * holder is active.
     */
    private void publishFailureUnlessSynthetic(String provider, String model, LlmErrorCategory category,
                                               String message, boolean terminal) {
        if (FakeLlmHolder.current() != null) {
            log.debug("FAKE_LLM active — provider failure event suppressed provider={} category={}", provider, category);
            return;
        }
        shared.events().publishEvent(LlmProviderFailureEvent.of(provider, model, category, message, terminal));
    }
}
