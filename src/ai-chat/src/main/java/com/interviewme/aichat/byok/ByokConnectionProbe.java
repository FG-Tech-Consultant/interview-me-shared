package com.interviewme.aichat.byok;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.lc4j.byok.ByokChatModelFactory;
import com.interviewme.aichat.lc4j.telemetry.TokenUsageAdapter;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.springframework.core.log.LogFormatUtils;
import org.springframework.http.HttpStatus;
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

    /** The probe's reply and the wall time of the provider call alone. */
    public record Result(LlmResponse response, long latencyMs) {}

    /**
     * Same steps, order and exceptions as the pre-053 inline code: build the client (model),
     * build the request, then time ONLY the provider call.
     *
     * @throws IllegalArgumentException for an unknown provider or a missing custom base URL
     */
    public Result probe(ByokModelSpec spec, String systemPrompt, String userMessage, int maxTokens) {
        var model = ByokChatModelFactory.create(spec, List.of());
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(systemPrompt), UserMessage.from(userMessage))
                .modelName(spec.model())
                .maxOutputTokens(maxTokens)
                .temperature(0.0)
                .build();
        long start = System.currentTimeMillis();
        ChatResponse response;
        try {
            response = model.chat(request);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        long latency = System.currentTimeMillis() - start;
        return new Result(TokenUsageAdapter.toLlmResponse(response, request, false,
                ByokChatModelFactory.providerLabel(spec), spec.model(), latency), latency);
    }

    /**
     * Translates a LangChain4j provider failure into the Spring web-client exception main's
     * {@code RestClient} threw for the same HTTP outcome: an HTTP status becomes
     * {@code HttpClientErrorException} / {@code HttpServerErrorException} with the
     * {@code DefaultResponseErrorHandler} message shape ({@code "401 Unauthorized: \"<body>\""}),
     * a transport failure becomes {@code ResourceAccessException}. Anything else is returned as is.
     * Used by the probe ({@code testConnection} catches these types) and by the BYOK router's
     * error-code mapping (which matches on the message text).
     */
    public static RuntimeException translate(RuntimeException error) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        for (Throwable t = error; t != null && seen.put(t, Boolean.TRUE) == null; t = t.getCause()) {
            if (t instanceof HttpException http) {
                HttpStatusCode status = HttpStatusCode.valueOf(http.statusCode());
                HttpStatus known = HttpStatus.resolve(http.statusCode());
                String statusText = known != null ? known.getReasonPhrase() : "";
                String bodyText = http.getMessage();
                byte[] body = bodyText == null ? null : bodyText.getBytes(StandardCharsets.UTF_8);
                String message = http.statusCode() + " " + statusText + ": "
                        + (bodyText == null || bodyText.isEmpty() ? "[no body]"
                            : LogFormatUtils.formatValue(bodyText, -1, true));
                if (status.is4xxClientError()) {
                    return HttpClientErrorException.create(message, status, statusText, null, body, StandardCharsets.UTF_8);
                }
                if (status.is5xxServerError()) {
                    return HttpServerErrorException.create(message, status, statusText, null, body, StandardCharsets.UTF_8);
                }
            }
            if (t instanceof IOException || t instanceof dev.langchain4j.exception.TimeoutException
                    || t instanceof java.nio.channels.UnresolvedAddressException
                    || t instanceof dev.langchain4j.exception.UnresolvedModelServerException) {
                return new ResourceAccessException("I/O error: " + t.getMessage());
            }
        }
        return error;
    }
}
