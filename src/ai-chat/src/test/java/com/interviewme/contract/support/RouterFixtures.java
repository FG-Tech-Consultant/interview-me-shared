package com.interviewme.contract.support;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.kit.LlmUsageEventRecorder;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.lc4j.byok.ByokModelCache;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
import com.interviewme.aichat.lc4j.model.ChatModelRegistryConfig;
import com.interviewme.aichat.lc4j.routing.RoutingChatModel;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.service.LlmPricingService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 C-010 — PER-BRANCH fixture (owner on the impl branches: WP-FOUND).
 *
 * <p>Builds the real {@link LlmRouterService} facade over ONE OpenAI-compatible provider
 * pointed at a base URL (the contract tests' {@code OpenAiStubServer}), plus spies on the
 * two side channels the contract pins: usage rows and provider-failure alert events.
 *
 * <p>The public API of this class (method names, signatures, the nested types) is part of
 * the contract and must stay the same on every branch; only the bodies change.
 *
 * <p>impl/langchain4j: the real wiring of this branch — a LangChain4j {@code OpenAiChatModel}
 * registered as an extra provider by {@link ChatModelRegistryConfig#build}, the
 * {@link RoutingChatModel} (with the {@link FakeChatModel} it swaps in for the chaos harness), the
 * {@link UsageTrackingChatModelListener} on every model, and the real
 * {@code LlmUsageTrackingService} over a capturing repository mock. The provider model talks real
 * HTTP to the stub, so LangChain4j's own client and exception mapping are what the contract sees.
 */
public final class RouterFixtures {

    /** Provider name of the single configured provider (default provider, routing off). */
    public static final String PROVIDER = "contract";
    /** Configured chat model of that provider. */
    public static final String MODEL = "contract-model";

    private RouterFixtures() {
    }

    /** One persisted usage row, framework-neutral. */
    public record UsageRecord(Long tenantId, Long userId, String source, String provider, String model,
                              String requestKind, int inputTokens, int outputTokens, int totalTokens,
                              String promptHash, Long chatSessionId, Integer turnIndex) {
    }

    /** The router plus its observed side effects. */
    public static final class Harness {
        private final LlmRouterService router;
        private final List<UsageRecord> usage;
        private final List<LlmProviderFailureEvent> failures;

        Harness(LlmRouterService router, List<UsageRecord> usage, List<LlmProviderFailureEvent> failures) {
            this.router = router;
            this.usage = usage;
            this.failures = failures;
        }

        public LlmRouterService router() {
            return router;
        }

        /** Usage rows written so far, in order. */
        public List<UsageRecord> usage() {
            return new ArrayList<>(usage);
        }

        /** Provider-failure alert events published so far, in order. */
        public List<LlmProviderFailureEvent> failures() {
            return new ArrayList<>(failures);
        }

        public List<LlmErrorCategory> failureCategories() {
            return failures.stream().map(LlmProviderFailureEvent::category).toList();
        }
    }

    /** A router whose only (default) provider is an OpenAI-compatible endpoint at {@code baseUrl}. */
    public static Harness openAiCompatible(String baseUrl) {
        AiProperties props = new AiProperties();
        props.setDefaultProvider(PROVIDER);
        AiProperties.ExtraProviderConfig cfg = new AiProperties.ExtraProviderConfig();
        cfg.setBaseUrl(baseUrl);
        cfg.setApiKey("contract-key");
        cfg.setChatModel(MODEL);
        props.getExtraProviders().put(PROVIDER, cfg);

        List<UsageRecord> usage = new CopyOnWriteArrayList<>();
        LlmUsageEventRepository repo = mock(LlmUsageEventRepository.class);
        when(repo.save(any(LlmUsageEvent.class))).thenAnswer(inv -> {
            LlmUsageEvent e = inv.getArgument(0);
            usage.add(new UsageRecord(e.getTenantId(), e.getUserId(), e.getSource(), e.getProvider(),
                    e.getModel(), e.getRequestKind(), e.getInputTokens(), e.getOutputTokens(),
                    e.getTotalTokens(), e.getPromptHash(), e.getChatSessionId(), e.getTurnIndex()));
            return e;
        });
        @SuppressWarnings("unchecked")
        ObjectProvider<MeterRegistry> meters = mock(ObjectProvider.class);
        LlmUsageTrackingService tracking = new LlmUsageTrackingService(new LlmPricingService(props),
                new LlmUsageEventRecorder(repo, meters));

        List<LlmProviderFailureEvent> failures = new CopyOnWriteArrayList<>();
        UsageTrackingChatModelListener listener = new UsageTrackingChatModelListener(tracking);
        ChatModelRegistry registry = ChatModelRegistryConfig.build(List.of(), props, listener);
        RoutingChatModel routing = new RoutingChatModel(registry, props, event -> {
            if (event instanceof LlmProviderFailureEvent f) failures.add(f);
        }, new FakeChatModel(List.of(listener)), 4, 10_000L);
        LlmRouterService router = new LlmRouterService(registry, props, new ByokModelCache(listener), routing);
        return new Harness(router, usage, failures);
    }
}
