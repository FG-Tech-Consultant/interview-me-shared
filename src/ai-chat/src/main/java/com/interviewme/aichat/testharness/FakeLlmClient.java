package com.interviewme.aichat.testharness;

import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * Spec 037 — synthesizes the five canonical {@link FakeLlmBehavior} responses without
 * touching any real provider HTTP.
 *
 * <p>Plain class, NOT a Spring {@code @Bean}. The router decorator
 * (see {@code LlmRouterService.invoke()}) instantiates a static singleton via
 * {@link #INSTANCE} and dispatches per-request based on {@link FakeLlmHolder#current()}.
 *
 * <p>Why not a bean: we deliberately do NOT swap the production
 * {@code LlmClient} bean. Real clients keep registering normally; the decorator
 * pattern checks the holder per-request. PROD code path = unchanged unless the
 * flag is enabled AND the holder is populated for a given request.
 */
@Slf4j
public final class FakeLlmClient implements LlmClient {

    /** Default canned content for {@link FakeLlmBehavior#OK}. */
    public static final String OK_CONTENT = "FAKE_OK_RESPONSE";
    /** Garbage payload — valid JSON, wrong shape. Downstream parsers/validators surface the error. */
    public static final String GARBAGE_CONTENT = "{\"unexpected_key\":\"definitely not what the parser wants\"}";
    /** Canonical timeout sleep (slightly above the 30s claude-proxy default; spec 037 §1 Open Q #3). */
    public static final long DEFAULT_TIMEOUT_SLEEP_MS = 30_100L;

    /** Singleton consumed by the {@code LlmRouterService} decorator hook. */
    public static final FakeLlmClient INSTANCE = new FakeLlmClient();

    private FakeLlmClient() {
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        FakeLlmHolder.Selection selection = FakeLlmHolder.current();
        FakeLlmBehavior behavior = selection != null ? selection.behavior() : FakeLlmBehavior.OK;
        long slowMs = selection != null ? selection.slowMs() : 0L;

        log.info("FAKE_LLM behavior={} slowMs={} threadId={}",
            behavior, slowMs, Thread.currentThread().threadId());

        return synthesize(behavior, slowMs, getProvider(), getModel());
    }

    /**
     * Synthesizes a response for the given behavior. Exposed so the router
     * decorator can call directly with the resolved provider/model (the real
     * client's {@code getProvider()} / effective model), preserving observability.
     */
    public static LlmResponse synthesize(FakeLlmBehavior behavior, long slowMs,
                                          String provider, String model) {
        return switch (behavior) {
            case OK -> okResponse(provider, model);
            case UNAVAILABLE -> throw new RuntimeException("connection refused (fake)");
            case TIMEOUT -> {
                sleepUninterruptibly(DEFAULT_TIMEOUT_SLEEP_MS);
                // If a watchdog (spec 038) doesn't trip first, we fall through to OK.
                yield okResponse(provider, model);
            }
            case GARBAGE -> new LlmResponse(GARBAGE_CONTENT, 100, 0, 100, provider, model, 12L);
            case SLOW -> {
                long clamped = Math.max(0L, Math.min(30_000L, slowMs == 0L ? 1500L : slowMs));
                sleepUninterruptibly(clamped);
                yield okResponse(provider, model);
            }
        };
    }

    private static LlmResponse okResponse(String provider, String model) {
        return new LlmResponse(OK_CONTENT, 42, 10, 52, provider, model, 15L);
    }

    private static void sleepUninterruptibly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public String getModel() {
        return "fake-model-v1";
    }

    @Override
    public String getProvider() {
        return "fake";
    }
}
