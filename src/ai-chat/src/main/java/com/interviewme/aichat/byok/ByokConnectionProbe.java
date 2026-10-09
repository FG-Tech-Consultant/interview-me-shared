package com.interviewme.aichat.byok;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.lc4j.byok.ByokChatModelFactory;
import com.interviewme.aichat.lc4j.telemetry.TokenUsageAdapter;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 C-006 — BYOK "test connection": one tiny completion straight to the user's
 * provider, described by a neutral {@link ByokModelSpec}.
 *
 * <p>Deliberately NOT routed through {@code LlmRouterService}: the probe bypasses the
 * concurrency gate, the fake-LLM decorator, usage tracking and failure alerting (a user's
 * mistyped key must not page the admin), and provider exceptions propagate unwrapped so
 * the caller can map them to a UI error code. Keeping it off the router also keeps the
 * BYOK settings endpoints out of the LLM-resilience validator's scope, as before.
 *
 * <p>Spec 053 L-010 — LangChain4j branch: the probe model comes from
 * {@link ByokChatModelFactory} (uncached, no listeners). LangChain4j's provider exceptions are
 * translated back into the Spring web-client exceptions the caller's error-code mapping was
 * written against (HTTP status → {@code HttpClientErrorException} / {@code HttpServerErrorException},
 * transport failure → {@code ResourceAccessException}), so the UI codes are unchanged.
 */
@Component
public class ByokConnectionProbe {

    /**
     * @throws IllegalArgumentException for an unknown provider or a missing custom base URL
     */
    public LlmResponse probe(ByokModelSpec spec, String systemPrompt, String userMessage, int maxTokens) {
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(systemPrompt), UserMessage.from(userMessage))
                .modelName(spec.model())
                .maxOutputTokens(maxTokens)
                .temperature(0.0)
                .build();
        var model = ByokChatModelFactory.create(spec, List.of());
        long start = System.currentTimeMillis();
        ChatResponse response;
        try {
            response = model.chat(request);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        return TokenUsageAdapter.toLlmResponse(response, request, false,
                ByokChatModelFactory.providerLabel(spec), spec.model(), System.currentTimeMillis() - start);
    }

    static RuntimeException translate(RuntimeException error) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        for (Throwable t = error; t != null && seen.put(t, Boolean.TRUE) == null; t = t.getCause()) {
            if (t instanceof HttpException http) {
                HttpStatusCode status = HttpStatusCode.valueOf(http.statusCode());
                byte[] body = http.getMessage() == null ? null : http.getMessage().getBytes(StandardCharsets.UTF_8);
                if (status.is4xxClientError()) {
                    return HttpClientErrorException.create(status, "provider error", null, body, StandardCharsets.UTF_8);
                }
                if (status.is5xxServerError()) {
                    return HttpServerErrorException.create(status, "provider error", null, body, StandardCharsets.UTF_8);
                }
            }
            if (t instanceof IOException || t instanceof dev.langchain4j.exception.TimeoutException
                    || t instanceof java.nio.channels.UnresolvedAddressException
                    || t instanceof dev.langchain4j.exception.UnresolvedModelServerException) {
                return new ResourceAccessException("provider unreachable: " + t.getClass().getSimpleName());
            }
        }
        return error;
    }
}
