package com.interviewme.lc4j.structured;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;

import java.util.List;

/**
 * Spec 053 L-064 — a LangChain4j {@link ChatModel} whose every call goes through one of the
 * router facade's completion methods ({@code completeWithByokModel} / {@code
 * completeWithRequestAudited}). Returned by {@code ByokAwareLlmRouter.chatModelForUser(..)}.
 *
 * <p>Going through the facade (rather than handing out the raw BYOK model) keeps everything
 * main applies to a user-routed call: the concurrency gate, the fake harness, the audit
 * {@link LlmRequest}, usage tracking with the right {@link LlmSource}, and the tracked (for
 * the proxy: normalised) token counts, which this model reports back as the response's
 * {@link TokenUsage} so callers that surface "tokens used" show main's number.
 *
 * <p>The AiServices request is flattened back into (system prompt, history): system messages
 * are joined, everything else is history. Sampling parameters are the facade's (the platform
 * {@code ai.chat.*} defaults), as on main.
 */
public final class FacadeChatModel implements ChatModel {

    /** One facade completion: (system prompt, history) → result. */
    @FunctionalInterface
    public interface Completion {
        LlmCompletionResult complete(String systemPrompt, List<LlmChatMessage> history);
    }

    private final LlmSource source;
    private final Completion completion;

    public FacadeChatModel(LlmSource source, Completion completion) {
        this.source = source;
        this.completion = completion;
    }

    /** Which path this model was resolved to: {@code BYOK_USER} or {@code PLATFORM_PROXY}. */
    public LlmSource source() {
        return source;
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        LlmRequest flat = LlmMessageMapper.toLlmRequest(request, null, null, null);
        LlmCompletionResult result = completion.complete(flat.systemPrompt(), flat.messages());
        LlmResponse response = result.response();
        StructuredCalls.recordServed(response.tokensUsed(), result.source());
        return ChatResponse.builder()
                .aiMessage(AiMessage.builder().text(response.content()).build())
                .tokenUsage(new TokenUsage(response.inputTokens(), response.outputTokens(), response.totalTokens()))
                .modelName(response.model())
                .finishReason(FinishReason.STOP)
                .build();
    }

    @Override
    public String toString() {
        return "FacadeChatModel{source=" + source + "}";
    }
}
