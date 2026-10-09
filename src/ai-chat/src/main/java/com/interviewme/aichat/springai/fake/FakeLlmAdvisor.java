package com.interviewme.aichat.springai.fake;

import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.springai.routing.RoutingChatModel;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;

/**
 * Spec 053 S-005 (C19) — the chaos-via-flag hook (Spec 037) as a {@link CallAdvisor}.
 *
 * <p>When {@link FakeLlmHolder} is set for the request thread (only possible with
 * {@code app.test.llm-fake.enabled=true}), the advisor short-circuits the chain: the
 * provider is never called, and a synthetic response from {@link FakeChatModel} is
 * returned, labelled with the provider/model the real call would have used (so usage rows
 * stay attributable). Because it runs inside {@code UsageTrackingAdvisor} (order 0), the
 * synthetic success is still tracked: the v1.61.1 readonly-tx regression catch.
 *
 * <p>A synthetic failure becomes {@link LlmUnavailableException} with the generic message
 * and publishes no {@code LlmProviderFailureEvent} (chaos must not page the admin).
 *
 * <p>Holder unset: a pass-through (PROD path unchanged).
 */
@Slf4j
public class FakeLlmAdvisor implements CallAdvisor {

    public static final int ORDER = 10;

    private final RoutingChatModel routing;

    public FakeLlmAdvisor(RoutingChatModel routing) {
        this.routing = routing;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        FakeLlmHolder.Selection fake = FakeLlmHolder.current();
        if (fake == null) {
            return chain.nextCall(request);
        }
        RoutingChatModel.Resolved target = routing.resolveForFake();
        ChatOptions options = request.prompt().getOptions();
        String model = options != null && options.getModel() != null ? options.getModel() : target.defaultModel();
        log.info("FAKE_LLM decorator active behavior={} provider={} model={}", fake.behavior(), target.provider(), model);
        ChatResponse response;
        try {
            response = FakeChatModel.synthesize(fake.behavior(), fake.slowMs(), target.provider(), model);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.debug("FAKE_LLM active — provider failure event suppressed provider={}", target.provider());
            throw new LlmUnavailableException("AI service temporarily unavailable", e);
        }
        return ChatClientResponse.builder().chatResponse(response).context(request.context()).build();
    }

    @Override
    public String getName() {
        return "FakeLlmAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
