package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.kit.LlmModelRefs;
import com.interviewme.aichat.kit.LlmUsageEventRecorder;
import com.interviewme.aichat.telemetry.LlmUsageContext;
import io.github.fhgomes.fhgkit.llm.AiCallOutcome;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorder;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorders;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Records one usage event per successful LLM completion.
 *
 * <p>fhg-kit alignment (wave 1): this class now builds one kit {@link AiUsageEvent}
 * per call — model, purpose ({@code request_kind}), outcome {@code OK}, exact token
 * usage, latency, tenant/user, the chat session as {@code correlationId}, the
 * conversation coordinates from {@link LlmUsageContext} as attributes, and the
 * {@link LlmPricingService} cost snapshot — and hands it to an {@link AiUsageRecorder}.
 * The recorder in production is {@link LlmUsageEventRecorder}, which writes the
 * {@code llm_usage_event} row exactly as before (same columns, same values, same
 * {@code REQUIRES_NEW}, same {@code gen_ai.*} meters).
 *
 * <p>Telemetry must NEVER fail the request that produced it: the recorder is wrapped
 * in {@link AiUsageRecorders#safe} (a failing write is logged and dropped) and event
 * construction itself — pricing included — sits in a defensive try/catch that
 * swallows to a WARN log, as before.
 *
 * <p>Snapshotting the cost (rather than joining a live price table at read time)
 * keeps historical audits stable when list prices change (Spec 049).
 */
@Service
@Slf4j
public class LlmUsageTrackingService {

    private final LlmPricingService pricingService;
    private final AiUsageRecorder recorder;

    public LlmUsageTrackingService(LlmPricingService pricingService, AiUsageRecorder recorder) {
        this.pricingService = pricingService;
        this.recorder = AiUsageRecorders.safe(recorder);
    }

    public void track(Long tenantId, Long userId, LlmSource source,
                      String provider, String model, String requestKind,
                      LlmResponse response, long latencyMs) {
        if (tenantId == null) {
            log.debug("usage_event skip — null tenantId provider={} kind={}", provider, requestKind);
            return;
        }
        try {
            recorder.record(toEvent(tenantId, userId, source, provider, model, requestKind, response, latencyMs));
        } catch (Exception ex) {
            log.warn("usage_event persist failed tenantId={} userId={} kind={} err={}",
                tenantId, userId, requestKind, ex.toString());
        }
    }

    /**
     * One success event. Package-visible so tests can pin the event shape without a
     * recorder. Token counts are exact (the provider's figures, verbatim; the
     * provider-reported total rides along as an attribute because prompt-cache
     * attribution can make it differ from input + output).
     */
    AiUsageEvent toEvent(Long tenantId, Long userId, LlmSource source,
                         String provider, String model, String requestKind,
                         LlmResponse response, long latencyMs) {
        ModelRef modelRef = LlmModelRefs.of(provider, model);
        TokenUsage tokens = TokenUsage.exact(
            Math.max(0, response.inputTokens()), Math.max(0, response.outputTokens()));

        AiUsageEvent.Builder event = AiUsageEvent.builder()
            .model(modelRef)
            .purpose(requestKind)
            .outcome(AiCallOutcome.OK)
            .tokens(tokens)
            .latency(Duration.ofMillis(Math.max(0, latencyMs)))
            .tenantId(String.valueOf(tenantId))
            .userId(userId != null ? String.valueOf(userId) : null)
            .attribute(LlmUsageEventRecorder.ATTR_SOURCE, source.name())
            .attribute(LlmUsageEventRecorder.ATTR_TOTAL_TOKENS, String.valueOf(response.totalTokens()))
            .cost(pricingService.estimate(modelRef, tokens));

        applyConversationScope(event);
        return event.build();
    }

    /**
     * Spec 049 — stamps the enclosing chat turn's coordinates. Null scope is the
     * normal case for non-conversational kinds (job description generation, salary
     * suggestion, LinkedIn draft), which simply leave the columns NULL.
     */
    private static void applyConversationScope(AiUsageEvent.Builder event) {
        LlmUsageContext.Scope scope = LlmUsageContext.current();
        if (scope == null) {
            return;
        }
        if (scope.chatSessionId() != null) {
            event.correlationId(String.valueOf(scope.chatSessionId()));
        }
        if (scope.sessionKind() != null) {
            event.attribute(LlmUsageEventRecorder.ATTR_SESSION_KIND, scope.sessionKind());
        }
        if (scope.turnIndex() != null) {
            event.attribute(LlmUsageEventRecorder.ATTR_TURN_INDEX, String.valueOf(scope.turnIndex()));
        }
        // Spec 050 — null when the call has no versioned template (HyDE, rerank).
        if (scope.promptHash() != null) {
            event.attribute(LlmUsageEventRecorder.ATTR_PROMPT_HASH, scope.promptHash());
        }
    }
}
