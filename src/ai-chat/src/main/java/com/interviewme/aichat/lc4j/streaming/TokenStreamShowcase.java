package com.interviewme.aichat.lc4j.streaming;

import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Spec 053 L-044 (C16, REQ-010) — token-level streaming with LangChain4j, as a showcase only.
 *
 * <p>Not wired anywhere: the public profile chat stays blocking (its SSE stream carries
 * {@code StageEvent}s and the final message, as on main), no endpoint changes, no Spring bean.
 * It shows the idiomatic shape — an AiServices method returning {@link TokenStream} over a
 * {@link StreamingChatModel} — and what adopting it would take: the router facade, the
 * concurrency gate, failover and usage tracking are all built on the blocking {@code ChatModel},
 * so a streaming path would need a streaming twin of each. The {@code LlmUsageContext}
 * thread-locals are not used here (callbacks may run on another thread).
 */
public final class TokenStreamShowcase {

    /** The streaming assistant. System prompt and question are template values, never template text. */
    interface StreamingAssistant {
        @SystemMessage("{{systemPrompt}}")
        @UserMessage("{{question}}")
        TokenStream answer(@V("systemPrompt") String systemPrompt, @V("question") String question);
    }

    private final StreamingAssistant assistant;

    public TokenStreamShowcase(StreamingChatModel model) {
        this.assistant = AiServices.builder(StreamingAssistant.class)
                .streamingChatModel(model)
                .build();
    }

    /**
     * Streams one answer.
     *
     * @param onToken receives each partial token as it arrives
     * @return completes with the full answer text, or exceptionally with the model's error
     */
    public CompletableFuture<String> stream(String systemPrompt, String question, Consumer<String> onToken) {
        CompletableFuture<String> done = new CompletableFuture<>();
        assistant.answer(systemPrompt, question)
                .onPartialResponse(onToken)
                .onCompleteResponse((ChatResponse response) -> done.complete(response.aiMessage().text()))
                .onError(done::completeExceptionally)
                .start();
        return done;
    }
}
