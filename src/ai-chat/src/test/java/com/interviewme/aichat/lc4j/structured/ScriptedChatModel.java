package com.interviewme.aichat.lc4j.structured;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Spec 053 L-065 — test double: a LangChain4j {@link ChatModel} that answers every call with a
 * scripted raw reply (synthetic text only), or throws. Records every request it received so
 * tests can assert on what AiServices actually sent.
 */
public final class ScriptedChatModel implements ChatModel {

    private final Supplier<String> reply;
    private final RuntimeException failure;
    private final List<ChatRequest> requests = new ArrayList<>();

    private ScriptedChatModel(Supplier<String> reply, RuntimeException failure) {
        this.reply = reply;
        this.failure = failure;
    }

    /** Answers {@code raw} to every call. */
    public static ScriptedChatModel replying(String raw) {
        return new ScriptedChatModel(() -> raw, null);
    }

    /** Throws {@code failure} on every call. */
    public static ScriptedChatModel failing(RuntimeException failure) {
        return new ScriptedChatModel(null, failure);
    }

    /** {@code raw == null} = the LLM call failed with {@code failure}. */
    public static ScriptedChatModel of(String raw, RuntimeException failure) {
        return raw == null ? failing(failure) : replying(raw);
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        requests.add(request);
        if (failure != null) {
            throw failure;
        }
        return ChatResponse.builder()
                .aiMessage(AiMessage.builder().text(reply.get()).build())
                .tokenUsage(new TokenUsage(100, 20, 120))
                .modelName("scripted-model")
                .finishReason(FinishReason.STOP)
                .build();
    }

    public List<ChatRequest> requests() {
        return requests;
    }

    public ChatRequest lastRequest() {
        return requests.isEmpty() ? null : requests.get(requests.size() - 1);
    }
}
