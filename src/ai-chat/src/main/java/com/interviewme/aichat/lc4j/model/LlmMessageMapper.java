package com.interviewme.aichat.lc4j.model;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-003 — the single translation point between the audit types every branch keeps
 * ({@link LlmRequest}, {@link LlmChatMessage}, {@link LlmResponse}, {@link LlmCompletionResult})
 * and LangChain4j's {@link ChatRequest} / {@link ChatMessage} / {@link ChatResponse}.
 *
 * <p>{@code rag_audit} and {@code chat_message} serialise the exact {@link LlmRequest}, so the
 * facade keeps building it itself and only converts it here; {@link #toLlmRequest} goes the other
 * way for callers that build a {@code ChatRequest} (AiServices) and still need the audit copy.
 *
 * <p>Role mapping: {@code system} → {@link SystemMessage}, {@code assistant} → {@link AiMessage},
 * anything else → {@link UserMessage} (main sent unknown roles verbatim; every caller uses
 * {@code user}/{@code assistant}). A blank system prompt is omitted — LangChain4j rejects a blank
 * {@code SystemMessage}, and a blank prompt carried no instructions on main either.
 */
public final class LlmMessageMapper {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_SYSTEM = "system";

    private LlmMessageMapper() {
    }

    /** {@link LlmRequest} → {@link ChatRequest} with model override, max tokens and temperature. */
    public static ChatRequest toChatRequest(LlmRequest request) {
        List<ChatMessage> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(SystemMessage.from(request.systemPrompt()));
        }
        if (request.messages() != null) {
            for (LlmChatMessage m : request.messages()) {
                messages.add(toChatMessage(m));
            }
        }
        ChatRequest.Builder builder = ChatRequest.builder()
                .messages(messages)
                .maxOutputTokens(request.maxTokens())
                .temperature(request.temperature());
        if (request.modelOverride() != null) {
            builder.modelName(request.modelOverride());
        }
        return builder.build();
    }

    public static ChatMessage toChatMessage(LlmChatMessage message) {
        String content = message.content() == null ? "" : message.content();
        String role = message.role() == null ? ROLE_USER : message.role();
        return switch (role) {
            case ROLE_ASSISTANT -> AiMessage.from(content);
            case ROLE_SYSTEM -> content.isBlank() ? UserMessage.from(content) : SystemMessage.from(content);
            default -> UserMessage.from(content);
        };
    }

    /** {@link ChatMessage} → {@link LlmChatMessage} (text only; tool messages are not used here). */
    public static LlmChatMessage toLlmChatMessage(ChatMessage message) {
        return switch (message) {
            case SystemMessage s -> new LlmChatMessage(ROLE_SYSTEM, s.text());
            case AiMessage a -> new LlmChatMessage(ROLE_ASSISTANT, a.text() == null ? "" : a.text());
            case UserMessage u -> new LlmChatMessage(ROLE_USER, userText(u));
            default -> new LlmChatMessage(ROLE_USER, String.valueOf(message));
        };
    }

    /**
     * {@link ChatRequest} → the audit {@link LlmRequest} for a request built elsewhere (AiServices).
     * System messages are joined (blank line) into {@code systemPrompt}; the rest become history.
     */
    public static LlmRequest toLlmRequest(ChatRequest request, String requestKind, Long userId, Long tenantId) {
        StringBuilder system = new StringBuilder();
        List<LlmChatMessage> history = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            if (m instanceof SystemMessage s) {
                if (!system.isEmpty()) system.append("\n\n");
                system.append(s.text());
            } else {
                history.add(toLlmChatMessage(m));
            }
        }
        Integer max = request.maxOutputTokens();
        Double temp = request.temperature();
        return new LlmRequest(system.toString(), history, max == null ? 0 : max, temp == null ? 0.0 : temp,
                request.modelName(), requestKind, userId, tenantId);
    }

    /** Joined text of every message, in order — the material {@code OpenAiUsage} estimates from. */
    public static List<String> texts(ChatRequest request) {
        List<String> out = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            switch (m) {
                case SystemMessage s -> out.add(s.text());
                case AiMessage a -> out.add(a.text());
                case UserMessage u -> out.add(userText(u));
                default -> { }
            }
        }
        return out;
    }

    /** Answer text of a response ({@code null} when the model returned none, as on main). */
    public static String text(ChatResponse response) {
        return response == null || response.aiMessage() == null ? null : response.aiMessage().text();
    }

    public static LlmCompletionResult toCompletionResult(LlmRequest request, LlmResponse response, LlmSource source) {
        return new LlmCompletionResult(request, response, source);
    }

    private static String userText(UserMessage u) {
        if (u.hasSingleText()) {
            return u.singleText();
        }
        StringBuilder sb = new StringBuilder();
        for (Content c : u.contents()) {
            if (c instanceof TextContent t) {
                sb.append(t.text());
            }
        }
        return sb.toString();
    }
}
