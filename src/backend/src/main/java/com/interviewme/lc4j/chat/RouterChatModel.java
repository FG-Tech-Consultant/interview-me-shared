package com.interviewme.lc4j.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;

import java.util.List;

/**
 * Spec 053 L-043 — the {@link ChatModel} the profile-chat assistant talks to, for one turn: it
 * hands the request AiServices built to {@link LlmRouterService#completeWithRequestAudited} (the
 * routed, gated, failover-capable, fakeable and usage-tracked path, tenant AI preferences applied)
 * and keeps the router's {@link LlmCompletionResult} — the exact request sent and the tracked
 * response (served provider/model, normalised token usage, latency) — for the turn's audit.
 *
 * <p>Why not {@code LlmRouterService.chatModel(..)}: that accessor routes, gates and tracks
 * exactly the same way, but it gives the caller no way to read back which provider/model served
 * the call or the normalised usage it recorded (they live on an inner {@code LlmCallContext}
 * scope closed before {@code chat(..)} returns). {@code chat_message} and {@code rag_audit} store
 * both, so the engine uses the facade method that returns them. If the foundation exposes the
 * served attempt later, this class reduces to {@code router.chatModel(provider, model)}.
 *
 * <p>Not thread-safe; build one per turn.
 */
final class RouterChatModel implements ChatModel {

    private final LlmRouterService router;
    private final Long tenantId;
    private final Long userId;
    private final String requestKind;
    private final String providerOverride;
    private final String modelOverride;

    private List<LlmChatMessage> lastSentHistory;
    private LlmCompletionResult lastResult;

    RouterChatModel(LlmRouterService router, Long tenantId, Long userId, String requestKind,
                    String providerOverride, String modelOverride) {
        this.router = router;
        this.tenantId = tenantId;
        this.userId = userId;
        this.requestKind = requestKind;
        this.providerOverride = providerOverride;
        this.modelOverride = modelOverride;
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        LlmRequest outgoing = LlmMessageMapper.toLlmRequest(request, requestKind, userId, tenantId);
        lastSentHistory = outgoing.messages();
        LlmCompletionResult result = router.completeWithRequestAudited(tenantId, userId, requestKind,
                providerOverride, modelOverride, outgoing.systemPrompt(), outgoing.messages());
        lastResult = result;
        LlmResponse response = result.response();
        String content = response.content();
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(content == null ? "" : content))
                .tokenUsage(new TokenUsage(response.inputTokens(), response.outputTokens(), response.totalTokens()))
                .modelName(response.model())
                .finishReason(FinishReason.STOP)
                .build();
    }

    /** The router's result of the last call, or {@code null} when no call completed. */
    LlmCompletionResult lastResult() {
        return lastResult;
    }

    /** The message list of the last call attempted (also when it failed), or {@code null}. */
    List<LlmChatMessage> lastSentHistory() {
        return lastSentHistory;
    }
}
