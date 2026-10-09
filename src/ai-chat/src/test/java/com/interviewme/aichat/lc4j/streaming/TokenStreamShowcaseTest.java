package com.interviewme.aichat.lc4j.streaming;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 053 L-044 — the unwired TokenStream showcase against a fake streaming model. */
class TokenStreamShowcaseTest {

    /** Emits the configured tokens one by one, then the joined answer (or fails). */
    static final class FakeStreamingChatModel implements StreamingChatModel {
        private final List<String> tokens;
        private final RuntimeException failure;
        final List<ChatRequest> requests = new ArrayList<>();

        FakeStreamingChatModel(List<String> tokens, RuntimeException failure) {
            this.tokens = tokens;
            this.failure = failure;
        }

        @Override
        public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
            requests.add(request);
            if (failure != null) {
                handler.onError(failure);
                return;
            }
            tokens.forEach(handler::onPartialResponse);
            handler.onCompleteResponse(ChatResponse.builder()
                    .aiMessage(AiMessage.from(String.join("", tokens))).build());
        }
    }

    @Test
    void streamsTokensThenCompletesWithTheFullAnswer() throws Exception {
        FakeStreamingChatModel model = new FakeStreamingChatModel(List.of("Candidate ", "Alpha ", "builds."), null);
        List<String> seen = new ArrayList<>();

        String answer = new TokenStreamShowcase(model)
                .stream("System {{not-a-var}}", "What does Candidate Alpha build? {x}", seen::add)
                .get(5, TimeUnit.SECONDS);

        assertThat(seen).containsExactly("Candidate ", "Alpha ", "builds.");
        assertThat(answer).isEqualTo("Candidate Alpha builds.");
        assertThat(model.requests.get(0).messages()).containsExactly(
                SystemMessage.from("System {{not-a-var}}"), UserMessage.from("What does Candidate Alpha build? {x}"));
    }

    @Test
    void modelErrorCompletesExceptionally() {
        FakeStreamingChatModel model = new FakeStreamingChatModel(List.of(), new IllegalStateException("stream down"));

        assertThatThrownBy(() -> new TokenStreamShowcase(model).stream("s", "q", t -> { }).get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasRootCauseMessage("stream down");
    }
}
