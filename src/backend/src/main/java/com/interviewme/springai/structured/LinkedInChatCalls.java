package com.interviewme.springai.structured;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.structured.StructuredCall;
import com.interviewme.aichat.springai.structured.StructuredOutputs;
import com.interviewme.common.util.TenantContext;
import com.interviewme.linkedin.dto.LinkedInLlmResult;
import com.interviewme.linkedin.model.ProfileSection;
import org.springframework.ai.converter.StructuredOutputConverter;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Spec 053 S-060 / S-063 (C18 + C20) — the LinkedIn profile analysis and inbox-draft calls,
 * replacing main's common {@code LlmClient} + sboot {@code LlmClientAdapter} with
 * {@code ChatClient...call().entity(..)}.
 *
 * <p>The legacy quirks are kept on purpose (spec Clarification 2):
 * <ul>
 *   <li>the system prompt is {@value #LEGACY_SYSTEM_PROMPT}; the whole task is the user prompt;</li>
 *   <li>the request kind is {@code UNSPECIFIED} and there is no user id;</li>
 *   <li>the tenant is read from {@link TenantContext} when the call is made (on the
 *       {@code @Async} analysis thread that is usually {@code null}, as on main);</li>
 *   <li>platform routed client, no BYOK; the callers keep their own 3-try retry loop
 *       (Spring AI retry is off).</li>
 * </ul>
 *
 * <p>Each reply binds to a record. Replies that do not bind go to main's parsers, so the
 * domain result is the one main produces for the same raw reply.
 */
@Component
public class LinkedInChatCalls {

    public static final String LEGACY_SYSTEM_PROMPT = "You are a helpful AI assistant.";

    // ── reply records ────────────────────────────────────────────────────────

    /**
     * Profile scoring reply. Both formats are accepted: the legacy {@code overallScore} and the
     * Module 30 {@code scores.overall}. {@code overallScore} is kept as a node because main
     * treats a present key differently from a missing one: Java {@code null} = missing, and a
     * present value that is not an int (including JSON {@code null}) is left to main's parser.
     */
    public record ScoreReply(JsonNode overallScore, Scores scores, List<SectionReply> sections) {
    }

    public record Scores(Double overall) {
    }

    public record SectionReply(String sectionName, Integer score, String explanation, String suggestion) {
    }

    public record SuggestionsReply(List<String> suggestions) {
    }

    /** Inbox-draft reply, and the resolved draft (main's defaults applied) returned to the service. */
    public record DraftReply(String category, String suggestedReply) {
    }

    private final LlmRouterService llmRouter;
    private final AiProperties aiProperties;

    public LinkedInChatCalls(LlmRouterService llmRouter, AiProperties aiProperties) {
        this.llmRouter = llmRouter;
        this.aiProperties = aiProperties;
    }

    // ── calls ────────────────────────────────────────────────────────────────

    /** Profile scoring. The prompt is the tenant-overridable scorer template, which fixes the format itself. */
    public LinkedInLlmResult score(String prompt, Function<String, LinkedInLlmResult> mainParser) {
        return call(prompt, scoreConverter(mainParser));
    }

    /** Additional suggestions for one section. */
    public List<String> suggestions(String prompt, Function<String, List<String>> mainParser) {
        return call(prompt, suggestionsConverter(mainParser));
    }

    /** Inbox draft: category (not yet validated against {@code DraftCategory}) and reply. */
    public DraftReply draft(String prompt, Function<String, DraftReply> mainParser) {
        return call(prompt, draftConverter(mainParser));
    }

    private <T> T call(String prompt, StructuredOutputConverter<T> converter) {
        Long tenantId = TenantContext.getTenantId();
        return StructuredCall.entity(llmRouter.chatClient(null, null), aiProperties, null, tenantId, null, null,
                LEGACY_SYSTEM_PROMPT, prompt, converter);
    }

    // ── converters ───────────────────────────────────────────────────────────

    static StructuredOutputConverter<LinkedInLlmResult> scoreConverter(Function<String, LinkedInLlmResult> mainParser) {
        return StructuredOutputs.json(ScoreReply.class, LinkedInChatCalls::cleanJsonResponse,
                (reply, raw) -> toResult(reply), mainParser, false);
    }

    private static boolean isInt(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToInt();
    }

    static StructuredOutputConverter<List<String>> suggestionsConverter(Function<String, List<String>> mainParser) {
        return StructuredOutputs.json(SuggestionsReply.class, LinkedInChatCalls::cleanJsonResponse,
                (reply, raw) -> toSuggestions(reply), mainParser, true);
    }

    static StructuredOutputConverter<DraftReply> draftConverter(Function<String, DraftReply> mainParser) {
        return StructuredOutputs.json(DraftReply.class, LinkedInChatCalls::cleanJsonResponse,
                (reply, raw) -> new DraftReply(
                        reply.category() != null ? reply.category() : "OTHER",
                        reply.suggestedReply() != null ? reply.suggestedReply() : raw),
                mainParser, true);
    }

    /** Main's scoring rules: clamp to 0..100, per-field defaults, every {@link ProfileSection} present. */
    static LinkedInLlmResult toResult(ScoreReply reply) {
        int overall;
        if (reply.overallScore() != null) {
            if (!isInt(reply.overallScore())) {
                return null;
            }
            overall = clamp(reply.overallScore().intValue());
        } else if (reply.scores() != null && reply.scores().overall() != null) {
            overall = clamp((int) reply.scores().overall().doubleValue());
        } else {
            overall = 50;
        }
        List<LinkedInLlmResult.SectionResult> sections = new ArrayList<>();
        if (reply.sections() != null) {
            for (SectionReply s : reply.sections()) {
                SectionReply section = s != null ? s : new SectionReply(null, null, null, null);
                sections.add(new LinkedInLlmResult.SectionResult(
                        section.sectionName() != null ? section.sectionName() : "OTHER",
                        clamp(section.score() != null ? section.score() : 50),
                        section.explanation() != null ? section.explanation() : "No explanation available",
                        section.suggestion() != null ? section.suggestion() : "No suggestion available"));
            }
        }
        for (ProfileSection section : ProfileSection.values()) {
            boolean found = sections.stream().anyMatch(r -> r.sectionName().equals(section.name()));
            if (!found) {
                sections.add(new LinkedInLlmResult.SectionResult(
                        section.name(), 0, "Section not analyzed", "Add this section to your profile"));
            }
        }
        return new LinkedInLlmResult(overall, sections);
    }

    /** Main's rules: a missing list is no suggestions; a null entry is left to main's parser. */
    static List<String> toSuggestions(SuggestionsReply reply) {
        if (reply.suggestions() == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String s : reply.suggestions()) {
            if (s == null) {
                return null;
            }
            out.add(s);
        }
        return out;
    }

    /** Main's fence strip for the LinkedIn replies. */
    static String cleanJsonResponse(String response) {
        String cleaned = response.trim();
        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.substring(7);
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.substring(3);
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        return cleaned.trim();
    }

    private static int clamp(int score) {
        return Math.max(0, Math.min(100, score));
    }
}
