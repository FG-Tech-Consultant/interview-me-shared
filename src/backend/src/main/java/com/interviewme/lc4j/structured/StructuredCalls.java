package com.interviewme.lc4j.structured;

import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.output.OutputParsingException;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Spec 053 L-060 (C18) — the glue every non-chat caller uses to talk to a LangChain4j
 * {@code AiServices} assistant.
 *
 * <ul>
 *   <li>{@link #assistant} builds the AiServices proxy over a model wrapped in a recorder that
 *       remembers the raw reply text of the last call on this thread;</li>
 *   <li>{@link #parseOrFallback} runs a structured call and, when LangChain4j cannot map the
 *       reply onto the record ({@link OutputParsingException}), hands the raw text to main's own
 *       parser for that caller, so the domain fallback (unparseable / manual entry / OTHER) is
 *       exactly main's;</li>
 *   <li>{@link #attributed} opens the {@link LlmCallContext} attribution scope (tenant, user,
 *       request kind) around every call of a model obtained from
 *       {@code LlmRouterService.chatModel(..)}, which otherwise routes the call untracked.</li>
 * </ul>
 *
 * <p>The claude-proxy ignores {@code response_format}, so no model handed to an assistant
 * advertises {@code RESPONSE_FORMAT_JSON_SCHEMA}: AiServices then appends its "You must answer
 * strictly in the following JSON format" instructions to the user message instead.
 */
public final class StructuredCalls {

    private static final ThreadLocal<String> LAST_REPLY = new ThreadLocal<>();
    private static final ThreadLocal<Served> LAST_SERVED = new ThreadLocal<>();

    /**
     * What the router tracked for the last call made on this thread through {@link #attributed} or
     * a {@link FacadeChatModel}: the normalised token count main's callers logged
     * ({@code LlmResponse.tokensUsed()}) and the {@link LlmSource}.
     */
    public record Served(int tokensUsed, LlmSource source) {
        static final Served NONE = new Served(0, LlmSource.PLATFORM_PROXY);
    }

    /** The {@link Served} record of the last call on this thread (never {@code null}). */
    public static Served lastServed() {
        Served s = LAST_SERVED.get();
        return s != null ? s : Served.NONE;
    }

    static void recordServed(int tokensUsed, LlmSource source) {
        LAST_SERVED.set(new Served(tokensUsed, source));
    }

    private StructuredCalls() {
    }

    /** An AiServices proxy of {@code type} over {@code model} (raw replies recorded for the fallback). */
    public static <A> A assistant(Class<A> type, ChatModel model) {
        return AiServices.builder(type).chatModel(recording(model)).build();
    }

    /**
     * Runs {@code call}; if LangChain4j could not parse the reply into the declared record, the
     * raw reply goes to {@code fallbackParser} (main's parser) instead. Other failures propagate.
     */
    public static <T> T parseOrFallback(Supplier<T> call, Function<String, T> fallbackParser) {
        LAST_REPLY.remove();
        try {
            return call.get();
        } catch (OutputParsingException e) {
            return fallbackParser.apply(LAST_REPLY.get());
        } finally {
            LAST_REPLY.remove();
        }
    }

    /**
     * The raw reply of the last assistant call on this thread, while inside
     * {@link #parseOrFallback} (for field-level fallbacks that main took from the raw text).
     */
    public static String lastReply() {
        return LAST_REPLY.get();
    }

    /** {@code delegate} with every call attributed to (tenant, user, kind) on the platform source. */
    public static ChatModel attributed(ChatModel delegate, Long tenantId, Long userId, String requestKind) {
        return attributed(delegate, () -> tenantId, userId, requestKind);
    }

    /**
     * As {@link #attributed(ChatModel, Long, Long, String)}, with the tenant read when the call
     * runs (C20 legacy callers read {@code TenantContext} at call time, as main's adapter did).
     */
    public static ChatModel attributed(ChatModel delegate, Supplier<Long> tenantId, Long userId, String requestKind) {
        return new Decorator(delegate) {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                LAST_SERVED.remove();
                try (LlmCallContext.Scope scope = LlmCallContext.open(tenantId.get(), userId, requestKind,
                        LlmSource.PLATFORM_PROXY, null)) {
                    ChatResponse response = delegate.chat(request);
                    var tracked = scope.context().response();
                    recordServed(tracked != null ? tracked.tokensUsed() : 0, LlmSource.PLATFORM_PROXY);
                    return response;
                }
            }
        };
    }

    static ChatModel recording(ChatModel delegate) {
        return new Decorator(delegate) {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                ChatResponse response = delegate.chat(request);
                LAST_REPLY.set(response.aiMessage() != null ? response.aiMessage().text() : null);
                return response;
            }
        };
    }

    /** Pass-through of the delegate's defaults; never advertises JSON-schema support. */
    private abstract static class Decorator implements ChatModel {
        private final ChatModel delegate;

        Decorator(ChatModel delegate) {
            this.delegate = delegate;
        }

        @Override
        public ChatRequestParameters defaultRequestParameters() {
            return delegate.defaultRequestParameters();
        }
    }
}
