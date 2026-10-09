package com.interviewme.aichat.springai.streaming;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 S-044 (C16, REQ-010) — the unwired streaming showcase over a fake streaming
 * model: chunks arrive in order through {@code ChatClient.stream().content()}. Synthetic data.
 */
class ChatClientStreamShowcaseTest {

    /** A fake {@code StreamingChatModel}: emits the scripted chunks, one {@link ChatResponse} each. */
    static final class FakeStreamingModel implements ChatModel {
        final AtomicReference<Prompt> seen = new AtomicReference<>();
        final List<String> chunks;

        FakeStreamingModel(String... chunks) {
            this.chunks = List.of(chunks);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            throw new UnsupportedOperationException("streaming only");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            seen.set(prompt);
            return Flux.fromIterable(chunks)
                    .map(c -> new ChatResponse(List.of(new Generation(new AssistantMessage(c)))));
        }
    }

    @Test
    void streamsTheChunksInOrder() {
        FakeStreamingModel model = new FakeStreamingModel("Candidate Alpha ", "builds ", "Kafka pipelines.");
        ChatClientStreamShowcase showcase = new ChatClientStreamShowcase(ChatClient.builder(model).build());

        List<String> received = showcase.stream("You answer about Candidate Alpha.", "What does Alpha build?")
                .collectList().block();

        assertThat(received).containsExactly("Candidate Alpha ", "builds ", "Kafka pipelines.");
        assertThat(model.seen.get().getInstructions().get(0)).isInstanceOf(SystemMessage.class);
        assertThat(model.seen.get().getUserMessage().getText()).isEqualTo("What does Alpha build?");
    }

    @Test
    void collectJoinsTheStream() {
        ChatClientStreamShowcase showcase = new ChatClientStreamShowcase(
                ChatClient.builder(new FakeStreamingModel("a", "b", "c")).build());

        assertThat(showcase.collect("system", "question")).isEqualTo("abc");
    }
}
