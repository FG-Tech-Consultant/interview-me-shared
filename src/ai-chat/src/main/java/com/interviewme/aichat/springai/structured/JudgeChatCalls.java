package com.interviewme.aichat.springai.structured;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import org.springframework.ai.converter.StructuredOutputConverter;

import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Spec 053 S-060 / S-061 (C18) — the RAGAS judge's grading call through a {@link
 * org.springframework.ai.chat.client.ChatClient}.
 *
 * <p>Same routing as main: {@code ai.eval.judge-provider} pins the provider (no failover),
 * {@code ai.eval.judge-model} is the per-call model override, and the call is tagged with the
 * judge's request kind. The judge prompts already spell out the JSON shape of each metric, so
 * no format instructions are appended.
 *
 * <p>The reply becomes a {@link JsonNode}: the framework path reads it when the (fence
 * stripped) reply is itself a JSON object or array; anything else (prose around the JSON, a
 * scalar, a truncated reply) goes to {@code mainParser}, main's balanced-brace extraction,
 * which keeps {@code null} = "not measured".
 */
public final class JudgeChatCalls {

    private final LlmRouterService llmRouter;
    private final AiProperties aiProperties;

    public JudgeChatCalls(LlmRouterService llmRouter, AiProperties aiProperties) {
        this.llmRouter = llmRouter;
        this.aiProperties = aiProperties;
    }

    /**
     * One grading call. Throws whatever the client throws (the caller maps failures to
     * {@code null}); returns {@code null} when the reply holds no usable JSON.
     */
    public JsonNode grade(Long tenantId, String requestKind, String systemPrompt, String userPrompt,
                          Function<String, JsonNode> mainParser) {
        return grade(tenantId, requestKind, blankToNull(aiProperties.getEval().getJudgeProvider()),
                blankToNull(aiProperties.getEval().getJudgeModel()), systemPrompt, userPrompt, mainParser);
    }

    /**
     * Spec 058 — one grading call pinned to {@code provider} / {@code model} as resolved by the
     * caller (cross-family judging); null provider = the router's default, null model = the
     * provider's default model.
     */
    public JsonNode grade(Long tenantId, String requestKind, String provider, String model,
                          String systemPrompt, String userPrompt, Function<String, JsonNode> mainParser) {
        return StructuredCall.entity(llmRouter.chatClient(provider, null), aiProperties, model,
                tenantId, null, requestKind, systemPrompt, userPrompt, converter(mainParser));
    }

    /** The judge's converter: a JSON container read by the framework mapper, else main's parser. */
    static StructuredOutputConverter<JsonNode> converter(Function<String, JsonNode> mainParser) {
        return StructuredOutputs.text(raw -> {
            JsonNode direct = readContainer(raw);
            return direct != null ? direct : mainParser.apply(raw);
        });
    }

    private static JsonNode readContainer(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = stripFence.apply(raw.trim());
        if (candidate.isEmpty() || (candidate.charAt(0) != '{' && candidate.charAt(0) != '[')) {
            return null;
        }
        try {
            JsonNode node = StructuredOutputs.STRICT_MAPPER.readTree(candidate);
            return node != null && node.isContainerNode() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Main's fence rule for the judge: drop the opening line and the last fence, if both exist. */
    private static final UnaryOperator<String> stripFence = candidate -> {
        if (candidate.startsWith("```")) {
            int firstNewline = candidate.indexOf('\n');
            int closing = candidate.lastIndexOf("```");
            if (firstNewline > 0 && closing > firstNewline) {
                return candidate.substring(firstNewline + 1, closing).trim();
            }
        }
        return candidate;
    };

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }
}
