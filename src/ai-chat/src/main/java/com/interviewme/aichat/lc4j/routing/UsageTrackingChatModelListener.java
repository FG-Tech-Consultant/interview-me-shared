package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.exception.LlmErrorResponseException;
import com.interviewme.aichat.lc4j.telemetry.TokenUsageAdapter;
import com.interviewme.aichat.resilience.LlmResponseGuard;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Spec 053 L-008 (C17) — writes exactly one {@code llm_usage_event} row per successful provider
 * call, as a LangChain4j {@link ChatModelListener} registered on every provider model, every BYOK
 * model and the {@code FakeChatModel} (the chaos harness must still hit the tracking path — the
 * v1.61.1 readonly-tx regression class).
 *
 * <ul>
 *   <li>{@code onRequest} copies the open {@link LlmCallContext} into the listener attributes;</li>
 *   <li>{@code onResponse} builds the {@link LlmResponse} with main's token rules
 *       ({@link TokenUsageAdapter}; OpenAI-compatible platform calls get the bogus-usage fix),
 *       calls {@link LlmUsageTrackingService#track} once (the prompt hash and turn scope come
 *       from {@code LlmUsageContext} on the same thread, as on main) and hands the response back
 *       to the context for the facade's audit result;</li>
 *   <li>a provider reply that {@link LlmResponseGuard} rejects (an error relayed as content, main
 *       v1.93.1) writes no row either: {@link RoutingChatModel} turns it into a failure right
 *       after this callback, exactly where main threw before {@code track()};</li>
 *   <li>{@code onError} does nothing — failed calls write no row (failures are alerted by the
 *       router's {@code LlmProviderFailureEvent}).</li>
 * </ul>
 * Without an open context (a model used outside the router) nothing is tracked: there is no
 * tenant to attribute the row to, and main skipped tenant-less rows too.
 */
@Component
@Slf4j
public class UsageTrackingChatModelListener implements ChatModelListener {

    static final String CONTEXT_ATTRIBUTE = UsageTrackingChatModelListener.class.getName() + ".context";

    private final LlmUsageTrackingService usageTrackingService;

    public UsageTrackingChatModelListener(LlmUsageTrackingService usageTrackingService) {
        this.usageTrackingService = usageTrackingService;
    }

    @Override
    public void onRequest(ChatModelRequestContext requestContext) {
        LlmCallContext ctx = LlmCallContext.current();
        if (ctx != null) {
            requestContext.attributes().put(CONTEXT_ATTRIBUTE, ctx);
        }
    }

    @Override
    public void onResponse(ChatModelResponseContext responseContext) {
        if (!(responseContext.attributes().get(CONTEXT_ATTRIBUTE) instanceof LlmCallContext ctx)) {
            return;
        }
        if (isErrorAsContent(responseContext)) {
            return;
        }
        long latency = ctx.attemptStartMillis() > 0 ? System.currentTimeMillis() - ctx.attemptStartMillis() : 0L;
        LlmResponse response = TokenUsageAdapter.toLlmResponse(responseContext.chatResponse(),
                responseContext.chatRequest(), ctx.openAiCompatible(), ctx.servedProvider(), ctx.servedModel(), latency);
        ctx.recordResponse(response);
        log.info("LLM response received provider={} input={} output={} total={} latencyMs={} source={}",
                ctx.servedProvider(), response.inputTokens(), response.outputTokens(),
                response.totalTokens(), latency, ctx.source());
        usageTrackingService.track(ctx.tenantId(), ctx.userId(), ctx.source(), ctx.servedProvider(),
                ctx.servedModel(), ctx.requestKind(), response, latency);
    }

    /** Same check as {@link RoutingChatModel}; the fake (chaos harness) is never checked, as on main. */
    private static boolean isErrorAsContent(ChatModelResponseContext responseContext) {
        if (FakeLlmHolder.current() != null) {
            return false;
        }
        var ai = responseContext.chatResponse() == null ? null : responseContext.chatResponse().aiMessage();
        try {
            LlmResponseGuard.check(ai == null ? null : ai.text());
            return false;
        } catch (LlmErrorResponseException e) {
            return true;
        }
    }

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        // Intentionally empty: a failed call writes no usage row (as on main).
    }
}
