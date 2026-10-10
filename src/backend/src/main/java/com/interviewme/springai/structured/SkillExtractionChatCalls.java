package com.interviewme.springai.structured;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.structured.StructuredCall;
import com.interviewme.aichat.springai.structured.StructuredOutputs;
import com.interviewme.graph.SkillExtractionService.ExtractedSkillEntry;
import org.springframework.ai.converter.StructuredOutputConverter;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec 053 S-060 (C18) — skill extraction as {@code ChatClient...call().entity(..)} with a
 * list type ({@code ParameterizedTypeReference<List<ExtractedSkillEntry>>}). Platform routed
 * client, no request kind (usage rows are {@code UNSPECIFIED}, as on main / c40dbcf).
 *
 * <p>The framework path reads the first {@code [...]} block of the reply (main's own
 * extraction rule), keeps entries with a non-blank name and defaults a missing category to
 * {@code Other}. Anything it cannot bind (prose only, malformed JSON, a null entry, a
 * non-string field) goes to main's parser, which returns an empty list on failure.
 */
@Component
public class SkillExtractionChatCalls {

    /** No request kind: main records skill extraction as {@code UNSPECIFIED}. */
    public static final String REQUEST_KIND = null;

    private static final Pattern JSON_ARRAY = Pattern.compile("\\[.*?]", Pattern.DOTALL);
    private static final ParameterizedTypeReference<List<ExtractedSkillEntry>> ENTRIES =
            new ParameterizedTypeReference<>() {
            };

    private final LlmRouterService llmRouter;
    private final AiProperties aiProperties;

    public SkillExtractionChatCalls(LlmRouterService llmRouter, AiProperties aiProperties) {
        this.llmRouter = llmRouter;
        this.aiProperties = aiProperties;
    }

    /**
     * @param mainParser main's parser for replies the framework path cannot bind
     * @return the extracted entries; {@code null} when the provider returned no text
     */
    public List<ExtractedSkillEntry> extract(Long tenantId, String systemPrompt, String text,
                                             Function<String, List<ExtractedSkillEntry>> mainParser) {
        return StructuredCall.entity(llmRouter.chatClient(null, null), aiProperties, null, tenantId, null,
                REQUEST_KIND, systemPrompt, text, converter(mainParser));
    }

    static StructuredOutputConverter<List<ExtractedSkillEntry>> converter(
            Function<String, List<ExtractedSkillEntry>> mainParser) {
        return StructuredOutputs.json(ENTRIES, SkillExtractionChatCalls::firstArray, SkillExtractionChatCalls::keepNamed,
                mainParser, true);
    }

    /** Main's extraction rule: the first (lazy) {@code [...]} block, or nothing. */
    static String firstArray(String content) {
        Matcher m = JSON_ARRAY.matcher(content);
        return m.find() ? m.group() : null;
    }

    /** Main's filter; a null entry declines (main failed the whole reply on it). */
    static List<ExtractedSkillEntry> keepNamed(List<ExtractedSkillEntry> entries, String raw) {
        List<ExtractedSkillEntry> out = new ArrayList<>();
        for (ExtractedSkillEntry e : entries) {
            if (e == null) {
                return null;
            }
            if (e.name() == null || e.name().isBlank()) {
                continue;
            }
            out.add(new ExtractedSkillEntry(e.name(), e.category() != null ? e.category() : "Other"));
        }
        return List.copyOf(out);
    }
}
