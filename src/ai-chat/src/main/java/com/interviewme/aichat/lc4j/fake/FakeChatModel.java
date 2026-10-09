package com.interviewme.aichat.lc4j.fake;

import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Spec 053 L-005 (C19) — the chaos harness as a LangChain4j {@link ChatModel}. Ports main's
 * {@code FakeLlmClient.synthesize} exactly: same five behaviours, same content, same token counts,
 * and the same exception (a bare {@code RuntimeException}, classified UNKNOWN) for UNAVAILABLE.
 *
 * <p>{@code RoutingChatModel} swaps it in for the real provider model when {@link FakeLlmHolder}
 * is populated for the request thread (only possible with {@code app.test.llm-fake.enabled=true}).
 * It carries the usage listener, so a synthetic success still writes its usage row — attributed
 * to the provider/model it stands in for, not to "fake".
 */
@Slf4j
public final class FakeChatModel implements ChatModel {

    /** Default canned content for {@link FakeLlmBehavior#OK}. */
    public static final String OK_CONTENT = "FAKE_OK_RESPONSE";
    /** Garbage payload — valid JSON, wrong shape. Downstream parsers/validators surface the error. */
    public static final String GARBAGE_CONTENT = "{\"unexpected_key\":\"definitely not what the parser wants\"}";
    /** Canonical timeout sleep (slightly above the 30s claude-proxy default; spec 037 §1 Open Q #3). */
    public static final long DEFAULT_TIMEOUT_SLEEP_MS = 30_100L;
    /** Model name reported when the fake is used on its own. */
    public static final String MODEL = "fake-model-v1";

    private final List<ChatModelListener> listeners;

    public FakeChatModel(List<ChatModelListener> listeners) {
        this.listeners = listeners == null ? List.of() : List.copyOf(listeners);
    }

    @Override
    public List<ChatModelListener> listeners() {
        return listeners;
    }

    @Override
    public ChatResponse doChat(ChatRequest chatRequest) {
        FakeLlmHolder.Selection selection = FakeLlmHolder.current();
        FakeLlmBehavior behavior = selection != null ? selection.behavior() : FakeLlmBehavior.OK;
        long slowMs = selection != null ? selection.slowMs() : 0L;
        log.info("FAKE_LLM behavior={} slowMs={} threadId={}", behavior, slowMs, Thread.currentThread().threadId());
        String model = chatRequest.modelName() != null ? chatRequest.modelName() : MODEL;
        return synthesize(behavior, slowMs, model);
    }

    /** Synthesizes the response for {@code behavior} (main's {@code FakeLlmClient.synthesize}). */
    public static ChatResponse synthesize(FakeLlmBehavior behavior, long slowMs, String model) {
        return switch (behavior) {
            case OK -> ok(model);
            case UNAVAILABLE -> throw new RuntimeException("connection refused (fake)");
            case TIMEOUT -> {
                sleepUninterruptibly(DEFAULT_TIMEOUT_SLEEP_MS);
                // If a watchdog (spec 038) doesn't trip first, we fall through to OK.
                yield ok(model);
            }
            case GARBAGE -> response(GARBAGE_CONTENT, new TokenUsage(100, 0, 100), model);
            case SLOW -> {
                long clamped = Math.max(0L, Math.min(30_000L, slowMs == 0L ? 1500L : slowMs));
                sleepUninterruptibly(clamped);
                yield ok(model);
            }
        };
    }

    private static ChatResponse ok(String model) {
        return response(OK_CONTENT, new TokenUsage(42, 10, 52), model);
    }

    private static ChatResponse response(String content, TokenUsage usage, String model) {
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(content))
                .tokenUsage(usage)
                .modelName(model)
                .finishReason(FinishReason.STOP)
                .build();
    }

    private static void sleepUninterruptibly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
