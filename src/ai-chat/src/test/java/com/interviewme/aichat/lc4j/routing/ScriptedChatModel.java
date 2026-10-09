package com.interviewme.aichat.lc4j.routing;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/** Test double: a provider {@link ChatModel} that replays scripted answers / failures and records requests. */
final class ScriptedChatModel implements ChatModel {

    private final ModelProvider provider;
    private final List<ChatModelListener> listeners;
    private final Deque<Supplier<ChatResponse>> script = new ArrayDeque<>();
    private Supplier<ChatResponse> fallback;
    final List<ChatRequest> requests = new CopyOnWriteArrayList<>();

    ScriptedChatModel(ModelProvider provider, List<ChatModelListener> listeners) {
        this.provider = provider;
        this.listeners = listeners;
    }

    static ChatResponse answer(String text, int in, int out) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text)).tokenUsage(new TokenUsage(in, out)).build();
    }

    ScriptedChatModel thenAnswer(String text) {
        script.add(() -> answer(text, 10, 5));
        return this;
    }

    ScriptedChatModel thenThrow(RuntimeException e) {
        script.add(() -> {
            throw e;
        });
        return this;
    }

    ScriptedChatModel always(Supplier<ChatResponse> reply) {
        this.fallback = reply;
        return this;
    }

    int calls() {
        return requests.size();
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        requests.add(request);
        Supplier<ChatResponse> next = script.isEmpty() ? fallback : script.poll();
        if (next == null) {
            throw new IllegalStateException("no scripted reply");
        }
        return next.get();
    }

    @Override
    public List<ChatModelListener> listeners() {
        return listeners;
    }

    @Override
    public ModelProvider provider() {
        return provider;
    }
}
