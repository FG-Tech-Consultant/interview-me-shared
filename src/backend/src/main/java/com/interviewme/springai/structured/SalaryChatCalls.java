package com.interviewme.springai.structured;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.structured.StructuredCall;
import com.interviewme.aichat.springai.structured.StructuredOutputs;
import com.interviewme.salary.dto.SalarySuggestion;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.StructuredOutputConverter;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Locale;
import java.util.function.Function;

/**
 * Spec 053 S-060 (C18) — the salary-suggestion call as
 * {@code ChatClient...call().entity(..)}: the reply binds to {@link SalaryReply} (its JSON
 * schema is appended to the user message, matching the shape the system prompt already asks
 * for) and becomes an {@code LLM}-sourced {@link SalarySuggestion}. Replies that do not bind
 * go to main's parser ({@code SalarySuggestionService.parseLlmJson}).
 *
 * <p>Bounds validation and every fallback reason stay in {@code SalarySuggestionService}.
 */
@Component
public class SalaryChatCalls {

    public static final String REQUEST_KIND = "SALARY_SUGGESTION";

    /** The JSON object the salary prompt asks for. */
    public record SalaryReply(String currency, Integer min, Integer max, String reasoning) {
    }

    private final AiProperties aiProperties;

    public SalaryChatCalls(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    /**
     * @param client     platform or BYOK client (the caller decides)
     * @param mainParser main's parser, used when the reply does not bind; null = unparseable
     * @return the parsed suggestion (bounds not yet checked; {@code null} when unparseable) and
     *         what was tracked for the call (tokens, source) for main's log line
     */
    public StructuredCall.Reply<SalarySuggestion> suggest(ChatClient client, Long tenantId, Long userId, String systemPrompt,
                                    String userMessage, Function<String, SalarySuggestion> mainParser) {
        return StructuredCall.reply(client, aiProperties, null, tenantId, userId, REQUEST_KIND,
                systemPrompt, userMessage, converter(mainParser));
    }

    static StructuredOutputConverter<SalarySuggestion> converter(Function<String, SalarySuggestion> mainParser) {
        return StructuredOutputs.json(SalaryReply.class, SalaryChatCalls::stripFence, SalaryChatCalls::toSuggestion,
                mainParser);
    }

    /** Main's defaults: no currency → unparseable (declined, so main's parser decides); min/max → -1; reasoning → "". */
    static SalarySuggestion toSuggestion(SalaryReply reply, String raw) {
        if (reply.currency() == null) {
            return null;
        }
        return new SalarySuggestion(
                reply.currency().toUpperCase(Locale.ROOT),
                reply.min() != null ? reply.min() : -1,
                reply.max() != null ? reply.max() : -1,
                SalarySuggestion.Source.LLM,
                reply.reasoning() != null ? reply.reasoning() : "",
                Instant.now(),
                false);
    }

    /** Main's fence strip for the salary reply (drop the opening fence line and a closing fence). */
    static String stripFence(String content) {
        String json = content.trim();
        if (json.startsWith("```")) {
            int firstNl = json.indexOf('\n');
            if (firstNl > 0) json = json.substring(firstNl + 1);
            if (json.endsWith("```")) json = json.substring(0, json.length() - 3);
            json = json.trim();
        }
        return json;
    }
}
