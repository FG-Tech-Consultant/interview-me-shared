package com.interviewme.service.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.springai.guardrail.TurnReminderAdvisor;
import com.interviewme.aichat.springai.prompt.SpringAiPromptAssemblerDelegate;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.telemetry.PromptHash;
import com.interviewme.service.ChatLanguagePolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 C-003 — the profile-chat system prompt as a pure function, moved verbatim out
 * of {@code ChatService.buildSystemPrompt} (and the "sandwich" turn reminder).
 *
 * <p>The output is byte-identical to what {@code ChatService} produced before the move;
 * the golden contract test pins it, and the framework branches must reproduce it with
 * their own template engines.
 *
 * <p>The source of every instruction is {@code rag-instructions.json} (in {@code sboot}
 * resources). When it cannot be loaded, the historical hard-coded fallback rules are used,
 * exactly as before.
 *
 * <p>impl/spring-ai (S-040): the prompt is rendered by {@link SpringAiPromptAssemblerDelegate}
 * from Spring AI {@code PromptTemplate}s ({@code springai.prompt.RagInstructionsTemplates}),
 * with every text passed as a value. The public API is unchanged.
 */
@Component
@Slf4j
public class ProfileChatPromptAssembler {

    /** Classpath location of the prompt instructions. */
    public static final String RESOURCE = "rag-instructions.json";

    private final JsonNode ragInstructions;
    private final String templateHash;

    /** Spring constructor: loads {@link #RESOURCE} from the classpath. */
    public ProfileChatPromptAssembler() {
        String raw = null;
        try (InputStream is = new ClassPathResource(RESOURCE).getInputStream()) {
            raw = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Could not load rag-instructions.json, using default system prompt: {}", e.getMessage());
        }
        JsonNode parsed = parse(raw);
        this.ragInstructions = parsed;
        this.templateHash = parsed == null ? null : PromptHash.of(raw);
        if (parsed != null) {
            log.info("Loaded RAG instructions from rag-instructions.json promptTemplateHash={}", templateHash);
        }
    }

    private ProfileChatPromptAssembler(JsonNode ragInstructions, String templateHash) {
        this.ragInstructions = ragInstructions;
        this.templateHash = templateHash;
    }

    /**
     * Builds an assembler from raw instruction JSON (tests, contract fixtures). A null or
     * unparseable value yields the fallback-rules assembler.
     */
    public static ProfileChatPromptAssembler fromJson(String rawInstructionsJson) {
        JsonNode parsed = parse(rawInstructionsJson);
        return new ProfileChatPromptAssembler(parsed, parsed == null ? null : PromptHash.of(rawInstructionsJson));
    }

    private static JsonNode parse(String raw) {
        if (raw == null) return null;
        try {
            return new ObjectMapper().readTree(raw);
        } catch (IOException e) {
            log.warn("Could not load rag-instructions.json, using default system prompt: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Spec 050 — content hash of {@code rag-instructions.json} (the stable instruction
     * surface), or {@code null} when it was not loaded.
     */
    public String templateHash() {
        return templateHash;
    }

    /** Whether the JSON instructions are loaded (false = fallback rules). */
    public boolean instructionsLoaded() {
        return ragInstructions != null;
    }

    /**
     * The configured off-topic redirect ({@code /guardrails/off_topic_response}), or
     * {@code null} when the instructions are not loaded.
     */
    public String offTopicResponse() {
        if (ragInstructions == null) return null;
        String text = ragInstructions.at("/guardrails/off_topic_response").asText();
        return text == null || text.isBlank() ? null : text;
    }

    /**
     * Spec 061 — the fixed refusal for a message in a language other than Portuguese, English or
     * Spanish ({@code /guardrails/language_policy/unsupported_language_response}); the
     * {@link ChatLanguagePolicy} copy when the JSON did not load or lacks it.
     */
    public String unsupportedLanguageResponse() {
        return SpringAiPromptAssemblerDelegate.unsupportedLanguageResponse(ragInstructions,
                ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
    }

    /**
     * Spec 051 — whether retrieval actually surfaced the candidate's beyond-work answer
     * for THIS question. The marker is the label {@code RagService} writes ahead of every
     * retrieved block, so this is a fact about the assembled context, not a guess about
     * the question's intent.
     */
    public static boolean hasBeyondWorkBlock(String retrievedContext) {
        return retrievedContext != null
            && retrievedContext.contains("--- " + ContentType.BEYOND_WORK.name() + " ---");
    }

    /**
     * The full system prompt.
     *
     * @param facts                 candidate fields
     * @param retrievedContext      CONTEXT block content (appended verbatim, never templated)
     * @param disabledGuardrails    Spec 045 test-mode toggles (empty/null = all on)
     * @param experimentalGuardrail test-mode candidate guardrail text appended last, or null
     */
    public String systemPrompt(ProfilePromptFacts facts, String retrievedContext,
                               Set<String> disabledGuardrails, String experimentalGuardrail) {
        // Spec 053 S-040 — composed from Spring AI templates; the experimental guardrail
        // (test mode) is the delegate's last block, appended AFTER everything else.
        return SpringAiPromptAssemblerDelegate.systemPrompt(ragInstructions,
                new SpringAiPromptAssemblerDelegate.Candidate(facts.fullName(), facts.headline(),
                        facts.summary(), facts.location(), facts.languages(), positions(facts.careerIndex())),
                retrievedContext, disabledGuardrails, experimentalGuardrail,
                ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE);
    }

    /** {@link #withTurnReminder(List, Set)} with every guardrail on. */
    public List<LlmChatMessage> withTurnReminder(List<LlmChatMessage> history) {
        return withTurnReminder(history, Set.of());
    }

    /**
     * Sandwich defense — v1.87.1's end-of-system-prompt scope check was not enough on
     * PROD (geography answered, redirect appended). The proxy inlines the system prompt
     * as leading text, so the strongest position is AFTER the visitor's question: append
     * a platform policy reminder to the LAST user message of the OUTGOING copy only
     * (nothing stored changes). Same Spec 045 gating as the blocks it reinforces; Spec 061 adds
     * the language policy line after the scope one (its own key, {@code languagePolicy}).
     *
     * @return {@code history} itself when nothing is appended, otherwise a new list
     */
    public List<LlmChatMessage> withTurnReminder(List<LlmChatMessage> history, Set<String> disabledGuardrails) {
        String reminder = turnReminder(disabledGuardrails);
        if (reminder == null || history == null || history.isEmpty()) {
            return history;
        }
        int lastUser = -1;
        for (int i = history.size() - 1; i >= 0; i--) {
            if ("user".equals(history.get(i).role())) { lastUser = i; break; }
        }
        if (lastUser < 0) {
            return history;
        }
        List<LlmChatMessage> reinforced = new ArrayList<>(history);
        LlmChatMessage m = reinforced.get(lastUser);
        reinforced.set(lastUser, new LlmChatMessage(m.role(), TurnReminderAdvisor.remind(m.content(), reminder)));
        return reinforced;
    }

    /**
     * Spec 053 S-041 — the sandwich reminder text for this turn, or {@code null} when none applies.
     * It is the scope reminder ({@code /guardrails/user_turn_reminder}; keys {@code scope} +
     * {@code offTopic}) followed, after one space, by the Spec 061 language reminder
     * ({@code /guardrails/language_policy/user_turn_reminder}, refusal filled in; key
     * {@code languagePolicy}); {@code null} when the instructions are not loaded, both parts are
     * disabled or blank (Spec 045). The Spring AI engine hands it to {@code TurnReminderAdvisor};
     * {@link #withTurnReminder(List, Set)} applies it to an audit-type message list. Both use
     * {@link TurnReminderAdvisor#remind(String, String)}.
     */
    public String turnReminder(Set<String> disabledGuardrails) {
        if (ragInstructions == null) {
            return null;
        }
        Set<String> disabled = disabledGuardrails == null ? Set.of() : disabledGuardrails;
        List<String> parts = new ArrayList<>();
        if (!disabled.contains("scope") && !disabled.contains("offTopic")) {
            String scope = ragInstructions.at("/guardrails/user_turn_reminder").asText();
            if (scope != null && !scope.isBlank()) parts.add(scope);
        }
        if (!disabled.contains("languagePolicy")) {
            String language = ragInstructions.at("/guardrails/language_policy/user_turn_reminder").asText();
            if (language != null && !language.isBlank()) {
                parts.add(ChatLanguagePolicy.fill(language, unsupportedLanguageResponse()));
            }
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /**
     * Spec 054 — appends the CAREER INDEX block for {@code positions} (nothing when empty or
     * null), rendered by the same Spring AI templates as {@link #systemPrompt}.
     */
    public static void appendCareerIndex(StringBuilder sb, List<ProfilePromptFacts.CareerPosition> positions) {
        sb.append(SpringAiPromptAssemblerDelegate.careerIndex(positions(positions)));
    }

    private static List<SpringAiPromptAssemblerDelegate.Position> positions(
            List<ProfilePromptFacts.CareerPosition> positions) {
        if (positions == null) return List.of();
        return positions.stream()
                .map(p -> new SpringAiPromptAssemblerDelegate.Position(p.company(), p.role(), p.start(), p.end(),
                        p.current()))
                .toList();
    }

    /** Spec 052 — renders a guardrail block as {@code TITLE:} followed by one {@code - rule} line each. */
    public static void appendRuleBlock(StringBuilder sb, String title, JsonNode rules) {
        if (rules == null || !rules.isArray() || rules.isEmpty()) {
            return;
        }
        sb.append("\n\n").append(title).append("\n");
        rules.forEach(r -> sb.append("- ").append(r.asText()).append("\n"));
    }
}
