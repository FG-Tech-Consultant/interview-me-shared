package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.lc4j.telemetry.TokenUsageAdapter;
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

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        // Intentionally empty: a failed call writes no usage row (as on main).
    }
}
