package com.interviewme.aichat.springai.structured;

import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Test double for the structured callers (Spec 053 S-065): a {@link ChatModel} that answers
 * every call with a scripted raw reply (or throws), and a {@link ChatClient} over it that
 * records each call's prompt and advisor params (tenant, user, request kind).
 *
 * <p>Synthetic data only.
 */
public final class ScriptedChatModel implements ChatModel {

    /** What one call carried. */
    public record Call(Prompt prompt, Map<String, Object> params) {
        public String requestKind() {
            return LlmAdvisorContext.requestKind(params);
        }

        public Long tenantId() {
            return LlmAdvisorContext.tenantId(params);
        }

        public Long userId() {
            return LlmAdvisorContext.userId(params);
        }

        public String userText() {
            return prompt.getUserMessage().getText();
        }

        public String systemText() {
            return prompt.getSystemMessage().getText();
        }
    }

    private final Supplier<String> reply;
    private final RuntimeException failure;
    private final List<Call> calls = new ArrayList<>();
    private final List<Prompt> modelPrompts = new ArrayList<>();

    private ScriptedChatModel(Supplier<String> reply, RuntimeException failure) {
        this.reply = reply;
        this.failure = failure;
    }

    public static ScriptedChatModel replying(String raw) {
        return new ScriptedChatModel(() -> raw, null);
    }

    public static ScriptedChatModel failing(RuntimeException failure) {
        return new ScriptedChatModel(() -> null, failure);
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        modelPrompts.add(prompt);
        if (failure != null) {
            throw failure;
        }
        return new ChatResponse(List.of(new Generation(new AssistantMessage(reply.get()))));
    }

    /** A client over this model that records each call. */
    public ChatClient client() {
        return ChatClient.builder(this).defaultAdvisors(new Recorder()).build();
    }

    /** Calls seen by {@link #client()} (with advisor params). */
    public List<Call> calls() {
        return calls;
    }

    /** Prompts that reached the model (after format instructions were appended). */
    public List<Prompt> modelPrompts() {
        return modelPrompts;
    }

    private final class Recorder implements CallAdvisor {
        @Override
        public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
            calls.add(new Call(request.prompt(), Map.copyOf(request.context())));
            return chain.nextCall(request);
        }

        @Override
        public String getName() {
            return "ScriptedRecorder";
        }

        @Override
        public int getOrder() {
            return 0;
        }
    }
}
