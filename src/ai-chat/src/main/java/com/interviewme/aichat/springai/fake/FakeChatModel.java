package com.interviewme.aichat.springai.fake;

import com.interviewme.aichat.springai.routing.RoutingChatModel;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

/**
 * Spec 053 S-005 (C19) — Spring AI port of main's {@code FakeLlmClient}: synthesizes the
 * five canonical {@link FakeLlmBehavior} responses without any provider HTTP.
 *
 * <p>Same content, same token counts and the same exception per behavior, so every
 * behavior classifies into the same {@code LlmErrorCategory} as on main:
 * <ul>
 *   <li>OK → {@link #OK_CONTENT}, 42 / 10 / 52 tokens;</li>
 *   <li>UNAVAILABLE → {@code RuntimeException("connection refused (fake)")} (UNKNOWN);</li>
 *   <li>TIMEOUT → sleeps {@link #DEFAULT_TIMEOUT_SLEEP_MS}, then OK;</li>
 *   <li>GARBAGE → {@link #GARBAGE_CONTENT}, 100 / 0 / 100 tokens;</li>
 *   <li>SLOW → sleeps {@code slowMs} clamped to [0, 30000] (0 → 1500), then OK.</li>
 * </ul>
 *
 * <p>Plain class, never a Spring bean. On this branch the harness hook is
 * {@link FakeLlmAdvisor}, which calls {@link #synthesize} with the provider/model the real
 * call would have used. Used directly as a {@link ChatModel} it reads the behavior from
 * {@link FakeLlmHolder} (OK when unset) and labels responses {@code fake / fake-model-v1}.
 */
@Slf4j
public final class FakeChatModel implements ChatModel {

    public static final String OK_CONTENT = "FAKE_OK_RESPONSE";
    public static final String GARBAGE_CONTENT = "{\"unexpected_key\":\"definitely not what the parser wants\"}";
    public static final long DEFAULT_TIMEOUT_SLEEP_MS = 30_100L;
    public static final String PROVIDER = "fake";
    public static final String MODEL = "fake-model-v1";

    public static final FakeChatModel INSTANCE = new FakeChatModel();

    private FakeChatModel() {
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        FakeLlmHolder.Selection selection = FakeLlmHolder.current();
        FakeLlmBehavior behavior = selection != null ? selection.behavior() : FakeLlmBehavior.OK;
        long slowMs = selection != null ? selection.slowMs() : 0L;
        log.info("FAKE_LLM behavior={} slowMs={} threadId={}", behavior, slowMs, Thread.currentThread().threadId());
        return synthesize(behavior, slowMs, PROVIDER, MODEL);
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return ChatOptions.builder().model(MODEL).build();
    }

    /**
     * Synthesizes the response for {@code behavior}, labelled with {@code provider} /
     * {@code model} in the response metadata (usage normalisation off: fake tokens are
     * recorded verbatim, as on main).
     */
    public static ChatResponse synthesize(FakeLlmBehavior behavior, long slowMs, String provider, String model) {
        return switch (behavior) {
            case OK -> response(OK_CONTENT, 42, 10, 52, provider, model);
            case UNAVAILABLE -> throw new RuntimeException("connection refused (fake)");
            case TIMEOUT -> {
                sleepUninterruptibly(DEFAULT_TIMEOUT_SLEEP_MS);
                yield response(OK_CONTENT, 42, 10, 52, provider, model);
            }
            case GARBAGE -> response(GARBAGE_CONTENT, 100, 0, 100, provider, model);
            case SLOW -> {
                long clamped = Math.max(0L, Math.min(30_000L, slowMs == 0L ? 1500L : slowMs));
                sleepUninterruptibly(clamped);
                yield response(OK_CONTENT, 42, 10, 52, provider, model);
            }
        };
    }

    private static ChatResponse response(String content, int in, int out, int total, String provider, String model) {
        ChatResponse raw = new ChatResponse(List.of(new Generation(new AssistantMessage(content))),
                ChatResponseMetadata.builder()
                        .model(model)
                        .usage(new DefaultUsage(in, out, total))
                        .build());
        return RoutingChatModel.stamp(raw, provider, model, false);
    }

    private static void sleepUninterruptibly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
