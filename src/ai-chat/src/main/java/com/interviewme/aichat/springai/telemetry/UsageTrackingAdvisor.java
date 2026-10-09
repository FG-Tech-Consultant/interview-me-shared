package com.interviewme.aichat.springai.telemetry;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.client.OpenAiUsage;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.Map;

/**
 * Spec 053 S-008 (C17) — the outermost {@link CallAdvisor} (order 0): one
 * {@code llm_usage_event} row per successful call through the routed {@code ChatClient},
 * including synthetic responses from {@code FakeLlmAdvisor} (order 10, inside it).
 *
 * <p>Reads the provider-reported {@code Usage} from the {@link ChatResponse} metadata and the
 * caller attribution (tenant, user, request kind, source) from the advisor context
 * ({@link LlmAdvisorContext}). Token counts are normalised with
 * {@link OpenAiUsage#normalise} for platform OpenAI-protocol providers only (the
 * claude-proxy bridge reports bogus prompt counts), exactly where main's hand-rolled
 * clients normalised. The conversation coordinates and prompt hash come from the
 * {@code LlmUsageContext} turn scope inside {@link LlmUsageTrackingService#track}, which
 * runs synchronously on the caller's thread.
 *
 * <p>The tracked {@link LlmResponse} is put in the response context under
 * {@link LlmAdvisorContext#LLM_RESPONSE}, so the router facade returns exactly what was
 * recorded. A failed call throws through this advisor and writes no row (as on main).
 */
@Slf4j
public class UsageTrackingAdvisor implements CallAdvisor {

    public static final int ORDER = 0;

    private final LlmUsageTrackingService usageTrackingService;

    public UsageTrackingAdvisor(LlmUsageTrackingService usageTrackingService) {
        this.usageTrackingService = usageTrackingService;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        long start = System.currentTimeMillis();
        ChatClientResponse response = chain.nextCall(request);
        long latency = System.currentTimeMillis() - start;

        ChatResponse chat = response.chatResponse();
        if (chat == null) {
            return response;
        }
        ChatResponseMetadata md = chat.getMetadata();
        String provider = md.get(LlmAdvisorContext.META_PROVIDER);
        String model = md.get(LlmAdvisorContext.META_MODEL);
        boolean normalise = Boolean.TRUE.equals(md.get(LlmAdvisorContext.META_NORMALISE_USAGE));

        OpenAiUsage.Tokens tokens = normalise
                ? OpenAiUsage.normalise(md.getUsage(), request.prompt())
                : LlmMessageMapper.rawTokens(md.getUsage());
        LlmResponse tracked = LlmMessageMapper.toLlmResponse(LlmMessageMapper.text(chat), tokens, provider, model,
                latency);

        Map<String, Object> ctx = request.context();
        Long tenantId = LlmAdvisorContext.tenantId(ctx);
        Long userId = LlmAdvisorContext.userId(ctx);
        String requestKind = LlmAdvisorContext.requestKind(ctx);
        LlmSource source = LlmAdvisorContext.source(ctx);

        log.info("LLM response received provider={} input={} output={} total={} latencyMs={} source={}",
                provider, tracked.inputTokens(), tracked.outputTokens(), tracked.totalTokens(), latency, source);

        usageTrackingService.track(tenantId, userId, source, provider, model, requestKind, tracked, latency);

        return response.mutate().context(LlmAdvisorContext.LLM_RESPONSE, tracked).build();
    }

    @Override
    public String getName() {
        return "UsageTrackingAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
