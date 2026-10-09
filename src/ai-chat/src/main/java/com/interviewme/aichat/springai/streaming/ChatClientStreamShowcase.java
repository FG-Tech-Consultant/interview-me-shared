package com.interviewme.aichat.springai.streaming;

import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Flux;

/**
 * Spec 053 S-044 (C16, REQ-010) — SHOWCASE ONLY, NOT WIRED: token streaming with
 * {@code ChatClient.stream().content()}.
 *
 * <p>The public profile chat stays blocking on every branch (its SSE endpoint streams
 * {@code StageEvent}s and then the final message, after the output guardrails ran on the
 * whole answer), so no endpoint changes. This class only shows what the framework offers:
 * a {@link Flux} of text chunks from any {@code StreamingChatModel}.
 *
 * <p>Caveats for COMPARISON.md: the routed {@code ChatClient}'s custom advisors
 * ({@code UsageTrackingAdvisor}, {@code FakeLlmAdvisor}, {@code GuardrailCallAdvisor}) are
 * {@code CallAdvisor}s only, so a stream through it would skip them (Spring AI applies
 * {@code StreamAdvisor}s to streams); and {@code RoutingChatModel} implements blocking
 * {@code call} only. A streaming port would need stream twins of each, which is why the
 * showcase takes a plain {@link ChatClient}. {@code LlmUsageContext} thread-locals are not
 * used (a Flux may hop threads).
 */
public final class ChatClientStreamShowcase {

    private final ChatClient chatClient;

    public ChatClientStreamShowcase(ChatClient chatClient) {
        this.chatClient = chatClient;
    }

    /** The answer as text chunks, in arrival order. */
    public Flux<String> stream(String systemPrompt, String question) {
        return chatClient.prompt()
                .system(systemPrompt)
                .user(question)
                .stream()
                .content();
    }

    /** Convenience for demos: the chunks joined (blocks until the stream completes). */
    public String collect(String systemPrompt, String question) {
        return String.join("", stream(systemPrompt, question).collectList().block());
    }
}
