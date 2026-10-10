package com.interviewme.aichat.springai.structured;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.List;

/**
 * Spec 053 S-060 (C18) — one non-chat LLM call through a {@link ChatClient}.
 *
 * <p>The prompt is built from the same {@link LlmRequest} the router facade builds for
 * {@code completeWithRequestAudited} (system message, one user message, {@code ai.chat}
 * max tokens and temperature, optional model override), so the wire request matches main's.
 * Usage attribution goes through the advisor params ({@link LlmAdvisorContext#params}); the
 * client's {@code UsageTrackingAdvisor} records one {@code llm_usage_event} row per call.
 *
 * <p>The client is either the platform client ({@code LlmRouterService.chatClient(..)}) or a
 * user's BYOK client ({@code ByokAwareLlmRouter.chatClientForUser(..)}); this class does not
 * care which. Provider failures surface as the client throws them
 * ({@link LlmUnavailableException} from the routing model), exactly where main's callers
 * caught them.
 */
public final class StructuredCall {

    /** {@code ChatResponse} metadata key a BYOK client uses to report the {@link LlmSource} of a call. */
    public static final String META_SOURCE = "im.source";

    private StructuredCall() {
    }

    /**
     * The reply converted by {@code converter}: {@link #reply} without the tracking details.
     */
    public static <T> T entity(ChatClient client, AiProperties aiProperties, String modelOverride,
                               Long tenantId, Long userId, String requestKind,
                               String systemPrompt, String userMessage,
                               StructuredOutputConverter<T> converter) {
        return reply(client, aiProperties, modelOverride, tenantId, userId, requestKind, systemPrompt, userMessage,
                converter).value();
    }

    /**
     * {@code client.prompt(..).call()}, then {@code converter.convert(text)} on the reply text.
     *
     * <p>Unlike {@code .call().entity(converter)}, the converter ALSO sees a {@code null} text
     * (Spring AI's {@code entity} returns {@code null} without calling it): main handed the raw
     * content, null included, to the caller's parser, so each caller keeps main's outcome for an
     * empty reply. The tracked response (normalised tokens, provider) and the
     * {@link LlmSource} come back for the callers that log them, as main did.
     */
    public static <T> Reply<T> reply(ChatClient client, AiProperties aiProperties, String modelOverride,
                                     Long tenantId, Long userId, String requestKind,
                                     String systemPrompt, String userMessage,
                                     StructuredOutputConverter<T> converter) {
        LlmRequest request = request(aiProperties, modelOverride, tenantId, userId, requestKind, systemPrompt,
                userMessage);
        ChatClientResponse response = client.prompt(LlmMessageMapper.toPrompt(request))
                .advisors(a -> a.params(LlmAdvisorContext.params(tenantId, userId, request.requestKind(),
                        LlmSource.PLATFORM_PROXY)))
                .call()
                .chatClientResponse();
        ChatResponse chat = response.chatResponse();
        String text = chat != null ? LlmMessageMapper.text(chat) : null;
        return new Reply<>(converter.convert(text), tracked(response), source(chat));
    }

    /**
     * A free-text call that also reports the tracked response (normalised tokens) and the
     * {@link LlmSource}, for callers that return those to the user.
     */
    public static TextReply text(ChatClient client, AiProperties aiProperties,
                                 Long tenantId, Long userId, String requestKind,
                                 String systemPrompt, String userMessage) {
        LlmRequest request = request(aiProperties, null, tenantId, userId, requestKind, systemPrompt, userMessage);
        ChatClientResponse response = client.prompt(LlmMessageMapper.toPrompt(request))
                .advisors(a -> a.params(LlmAdvisorContext.params(tenantId, userId, request.requestKind(),
                        LlmSource.PLATFORM_PROXY)))
                .call()
                .chatClientResponse();
        LlmResponse llmResponse = tracked(response);
        if (llmResponse == null) {
            throw new LlmUnavailableException("AI service temporarily unavailable");
        }
        return new TextReply(llmResponse.content(), llmResponse, source(response.chatResponse()));
    }

    /** What usage tracking recorded for the call (platform: response context; BYOK: response metadata). */
    private static LlmResponse tracked(ChatClientResponse response) {
        Object tracked = response.context().get(LlmAdvisorContext.LLM_RESPONSE);
        ChatResponse chat = response.chatResponse();
        if (tracked == null && chat != null) {
            tracked = chat.getMetadata().get(LlmAdvisorContext.LLM_RESPONSE);
        }
        return tracked instanceof LlmResponse r ? r : null;
    }

    private static LlmSource source(ChatResponse chat) {
        Object source = chat != null ? chat.getMetadata().get(META_SOURCE) : null;
        return source instanceof LlmSource s ? s : LlmSource.PLATFORM_PROXY;
    }

    static LlmRequest request(AiProperties aiProperties, String modelOverride, Long tenantId, Long userId,
                              String requestKind, String systemPrompt, String userMessage) {
        return new LlmRequest(
                systemPrompt,
                List.of(new LlmChatMessage("user", userMessage)),
                aiProperties.getChat().getMaxTokens(),
                aiProperties.getChat().getTemperature(),
                modelOverride,
                requestKind != null ? requestKind : LlmAdvisorContext.DEFAULT_REQUEST_KIND,
                userId,
                tenantId);
    }

    /** A converted reply with what was tracked for it ({@code response} is null only if nothing was tracked). */
    public record Reply<T>(T value, LlmResponse response, LlmSource source) {
    }

    /** A free-text reply with what was tracked for it. */
    public record TextReply(String content, LlmResponse response, LlmSource source) {
    }
}
