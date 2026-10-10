package com.interviewme.aichat.byok;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Spec 053 C-006 — BYOK "test connection": one tiny completion straight to the user's
 * provider, described by a neutral {@link ByokModelSpec}.
 *
 * <p>Deliberately NOT routed through {@code LlmRouterService}: the probe bypasses the
 * concurrency gate, the fake-LLM decorator, usage tracking and failure alerting (a user's
 * mistyped key must not page the admin), and provider exceptions propagate unwrapped so
 * the caller can map them to a UI error code. Keeping it off the router also keeps the
 * BYOK settings endpoints out of the LLM-resilience validator's scope, as before.
 *
 * <p>Same steps, order and exceptions as the pre-053 inline code: build the client, build
 * the request, then time ONLY the provider call.
 */
@Component
public class ByokConnectionProbe {

    /** The probe's reply and the wall time of the provider call alone. */
    public record Result(LlmResponse response, long latencyMs) {}

    private final ByokLlmClientFactory clientFactory = new ByokLlmClientFactory();

    /**
     * @throws IllegalArgumentException for an unknown provider or a missing custom base URL
     */
    public Result probe(ByokModelSpec spec, String systemPrompt, String userMessage, int maxTokens) {
        LlmClient client = clientFactory.build(spec);
        LlmRequest probe = new LlmRequest(systemPrompt, List.of(new LlmChatMessage("user", userMessage)),
                maxTokens, 0.0, spec.model());
        long start = System.currentTimeMillis();
        LlmResponse response = client.complete(probe);
        long latency = System.currentTimeMillis() - start;
        return new Result(response, latency);
    }
}
