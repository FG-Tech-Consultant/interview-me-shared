package com.interviewme.aichat.byok;

import com.google.genai.errors.ApiException;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.springai.byok.ByokChatModel;
import com.interviewme.aichat.springai.byok.ByokChatModelFactory;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.SpringAiErrorClassifier;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;

/**
 * Spec 053 C-006 — BYOK "test connection": one tiny completion straight to the user's
 * provider, described by a neutral {@link ByokModelSpec}.
 *
 * <p>Deliberately NOT routed through {@code LlmRouterService}: the probe bypasses the
 * concurrency gate, the fake-LLM decorator, usage tracking and failure alerting (a user's
 * mistyped key must not page the admin), and provider exceptions propagate so the caller
 * can map them to a UI error code. Keeping it off the router also keeps the BYOK settings
 * endpoints out of the LLM-resilience validator's scope, as before.
 *
 * <p>Spec 053 S-010 — on {@code impl/spring-ai} the model comes from
 * {@link ByokChatModelFactory} (never cached: a probe must test the key as typed). Spring AI
 * reports HTTP failures as {@code NonTransientAiException} / {@code TransientAiException}
 * (status in the message) and Gemini as a genai {@code ApiException}; the probe rethrows
 * them as Spring's {@link HttpClientErrorException} / {@link HttpServerErrorException} with
 * the same status, which is what the caller's error-code mapping has always caught.
 * Any other {@code RestClientException} (transport, unknown status code, unreadable body)
 * leaves as a {@link ResourceAccessException}, so the caller catches exactly
 * {@code HttpClientErrorException}, {@code HttpServerErrorException} and
 * {@code ResourceAccessException} (all {@code RestClientException}s, which the caller maps
 * exactly as before).
 *
 * <p>Same steps, order and exceptions as the pre-053 inline code: build the model, build
 * the request, then time ONLY the provider call.
 */
@Component
public class ByokConnectionProbe {

    /** The probe's reply and the wall time of the provider call alone. */
    public record Result(LlmResponse response, long latencyMs) {}

    private final ByokChatModelFactory modelFactory = new ByokChatModelFactory();

    /**
     * @throws IllegalArgumentException for an unknown provider or a missing custom base URL
     */
    public Result probe(ByokModelSpec spec, String systemPrompt, String userMessage, int maxTokens) {
        ByokChatModel model = modelFactory.create(spec);
        LlmRequest probe = new LlmRequest(systemPrompt, List.of(new LlmChatMessage("user", userMessage)),
                maxTokens, 0.0, spec.model());
        long start = System.currentTimeMillis();
        ChatResponse response;
        try {
            response = model.chatModel().call(LlmMessageMapper.toPrompt(probe));
        } catch (RuntimeException e) {
            throw asHttpException(e);
        }
        long latency = System.currentTimeMillis() - start;
        return new Result(LlmMessageMapper.toLlmResponse(LlmMessageMapper.text(response),
                LlmMessageMapper.rawTokens(response.getMetadata().getUsage()), model.provider(), spec.model(), latency),
                latency);
    }

    static RuntimeException asHttpException(RuntimeException e) {
        Integer status = null;
        for (Throwable t = e; t != null && status == null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof RestClientResponseException) {
                return transportUnlessStatus(e);
            }
            if (t instanceof NonTransientAiException || t instanceof TransientAiException) {
                status = SpringAiErrorClassifier.statusOf(t.getMessage());
            } else if (t instanceof ApiException api && api.code() >= 400) {
                status = api.code();
            }
        }
        if (status == null || status < 400) {
            return transportUnlessStatus(e);
        }
        HttpStatusCode code = HttpStatusCode.valueOf(status);
        RuntimeException mapped = status >= 500
                ? HttpServerErrorException.create(code, "provider error", null, null, null)
                : HttpClientErrorException.create(code, "provider error", null, null, null);
        mapped.initCause(e);
        return mapped;
    }

    /**
     * Spring web-client errors that carry no usable HTTP status (an unknown status code, an
     * unreadable response body) become a {@link ResourceAccessException}, which the caller maps
     * to PROVIDER_UNREACHABLE as it always did for {@code RestClientException}. Status errors
     * and transport errors pass through unchanged; anything else is not a web-client error.
     */
    static RuntimeException transportUnlessStatus(RuntimeException e) {
        if (e instanceof RestClientException
                && !(e instanceof HttpStatusCodeException)
                && !(e instanceof ResourceAccessException)) {
            ResourceAccessException mapped = new ResourceAccessException("provider error");
            mapped.initCause(e);
            return mapped;
        }
        return e;
    }
}
