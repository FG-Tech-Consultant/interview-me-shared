package com.interviewme.aichat.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.lc4j.structured.JudgeAssistant;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagasEvaluationService;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Spec 050 — the grading LLM, isolated behind one call.
 *
 * <p>Two things this fixes about the pre-050 judge:
 *
 * <ul>
 *   <li><b>Independence.</b> The old judge went through the plain router, so the same
 *       model that wrote the answer graded it. LLM judges favour their own generations,
 *       which biases faithfulness upward exactly where it should catch problems.
 *       {@code ai.eval.judge-provider} / {@code judge-model} pin a different grader.</li>
 *   <li><b>Attribution.</b> Judge calls are tagged {@code RAGAS_EVAL} so they are
 *       separable from conversation spend rather than inflating it.</li>
 * </ul>
 *
 * <p>Replies are parsed as JSON. The old regex-over-prose approach silently returned an
 * empty score map whenever the model varied its wording, and an empty map is
 * indistinguishable from "the judge said nothing was wrong".
 */
@Component
@Slf4j
public class JudgeClient {

    private final LlmRouterService llmRouter;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JudgeClient(LlmRouterService llmRouter, AiProperties aiProperties) {
        this.llmRouter = llmRouter;
        this.aiProperties = aiProperties;
    }

    /**
     * Spec 058 — per-thread judge provider, set by {@link #withProvider}. Lets one caller
     * grade an answer with the OTHER model family than the one that wrote it (cross-family
     * judging) without threading a parameter through every RAGAS metric.
     */
    private static final ThreadLocal<String> PROVIDER_OVERRIDE = new ThreadLocal<>();

    /** Model the judge is pinned to, or null when it follows the router's default. */
    public String judgeModel() {
        String override = PROVIDER_OVERRIDE.get();
        String configuredProvider = blankToNull(aiProperties.getEval().getJudgeProvider());
        String model = blankToNull(aiProperties.getEval().getJudgeModel());
        if (override != null && !override.equals(configuredProvider)) {
            // The pinned model belongs to the configured provider; record the provider we used.
            return "provider:" + override;
        }
        return model != null ? model : (override != null ? "provider:" + override : null);
    }

    /**
     * Spec 058 — the judge provider for an answer written by {@code generatorProvider}:
     * the other family when {@code ai.eval.cross-family} is on (openai = claude-proxy,
     * codex = codex-proxy), otherwise null (use the pinned / default judge).
     */
    public String crossFamilyJudge(String generatorProvider) {
        if (!aiProperties.getEval().isCrossFamily() || generatorProvider == null) {
            return null;
        }
        return switch (generatorProvider) {
            case "openai" -> "codex";
            case "codex" -> "openai";
            default -> null;
        };
    }

    /** Runs {@code body} with the judge pinned to {@code provider} (null = no override). */
    public <T> T withProvider(String provider, Supplier<T> body) {
        if (provider == null) {
            return body.get();
        }
        String previous = PROVIDER_OVERRIDE.get();
        PROVIDER_OVERRIDE.set(provider);
        try {
            return body.get();
        } finally {
            if (previous == null) PROVIDER_OVERRIDE.remove(); else PROVIDER_OVERRIDE.set(previous);
        }
    }

    /**
     * Runs one grading call and returns the parsed JSON body.
     *
     * @return the parsed root node, or {@code null} if the call failed or the reply
     *         held no JSON — callers must treat null as "not measured", never as zero
     */
    public JsonNode askJson(Long tenantId, String systemPrompt, String userPrompt) {
        String raw;
        // Spec 053 L-061 — the grading call is a LangChain4j AiServices method over the router's
        // model accessor (pinned judge provider/model, else routed), attributed to RAGAS_EVAL.
        try (LlmCallContext.Scope ignored = LlmCallContext.open(tenantId, null, RagasEvaluationService.REQUEST_KIND,
                LlmSource.PLATFORM_PROXY, null)) {
            // Spec 058 — the cross-family override (withProvider) picks the provider/model.
            ChatModel model = llmRouter.chatModel(judgeProviderForCall(), judgeModelForCall());
            raw = AiServices.create(JudgeAssistant.class, model).grade(systemPrompt, userPrompt);
        } catch (Exception e) {
            log.warn("RAGAS judge call failed tenantId={}: {}", tenantId, e.toString());
            return null;
        }
        return parseJson(raw);
    }

    private String judgeProviderForCall() {
        String override = PROVIDER_OVERRIDE.get();
        return override != null ? override : blankToNull(aiProperties.getEval().getJudgeProvider());
    }

    private String judgeModelForCall() {
        String override = PROVIDER_OVERRIDE.get();
        String configuredProvider = blankToNull(aiProperties.getEval().getJudgeProvider());
        if (override != null && !override.equals(configuredProvider)) {
            return null; // the override provider's own default model
        }
        return blankToNull(aiProperties.getEval().getJudgeModel());
    }

    /**
     * Extracts the first JSON value from a model reply.
     *
     * <p>Models wrap JSON in prose or fenced code blocks even when told not to, so a
     * strict parse would throw away otherwise valid gradings. Scans for the outermost
     * balanced {@code {...}} or {@code [...]} instead.
     */
    JsonNode parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String candidate = raw.trim();
        // Strip a ```json fence if present.
        if (candidate.startsWith("```")) {
            int firstNewline = candidate.indexOf('\n');
            int closing = candidate.lastIndexOf("```");
            if (firstNewline > 0 && closing > firstNewline) {
                candidate = candidate.substring(firstNewline + 1, closing).trim();
            }
        }
        String json = extractBalanced(candidate);
        if (json == null) {
            log.debug("RAGAS judge reply held no JSON: {}", abbreviate(candidate));
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.debug("RAGAS judge reply was not valid JSON: {}", abbreviate(json));
            return null;
        }
    }

    /** Returns the first balanced JSON object/array in {@code s}, ignoring braces inside strings. */
    private static String extractBalanced(String s) {
        int start = -1;
        char open = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '[') {
                start = i;
                open = c;
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        char close = open == '{' ? '}' : ']';
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && inString) {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return s.substring(start, i + 1);
                }
            }
        }
        return null; // unbalanced — truncated reply
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    private static String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }
}
