package com.interviewme.service.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.lc4j.prompt.RagInstructionsTemplates;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.telemetry.PromptHash;
import com.interviewme.model.JobExperience;
import com.interviewme.lc4j.chat.Lc4jPromptAssemblerDelegate;
import com.interviewme.service.ChatLanguagePolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 C-003 — the profile-chat system prompt as a pure function, moved verbatim out
 * of {@code ChatService.buildSystemPrompt} (and the "sandwich" turn reminder).
 *
 * <p>impl/langchain4j (L-040): the public API is unchanged; the text is rendered by
 * {@link Lc4jPromptAssemblerDelegate} from LangChain4j {@code PromptTemplate}s
 * ({@link RagInstructionsTemplates}), with every variable part passed as a template value.
 * This class still loads and hashes {@code rag-instructions.json}.
 *
 * <p>The output is byte-identical to what {@code ChatService} produced before the move;
 * the golden contract test pins it, and the framework branches must reproduce it with
 * their own template engines.
 *
 * <p>The source of every instruction is {@code rag-instructions.json} (in {@code sboot}
 * resources). When it cannot be loaded, the historical hard-coded fallback rules are used,
 * exactly as before.
 */
@Component
@Slf4j
public class ProfileChatPromptAssembler {

    /** Classpath location of the prompt instructions. */
    public static final String RESOURCE = "rag-instructions.json";

    private final JsonNode ragInstructions;
    private final String templateHash;
    private final Lc4jPromptAssemblerDelegate delegate;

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
        this.delegate = new Lc4jPromptAssemblerDelegate(RagInstructionsTemplates.of(parsed,
                ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE));
        if (parsed != null) {
            log.info("Loaded RAG instructions from rag-instructions.json promptTemplateHash={}", templateHash);
        }
    }

    private ProfileChatPromptAssembler(JsonNode ragInstructions, String templateHash) {
        this.ragInstructions = ragInstructions;
        this.templateHash = templateHash;
        this.delegate = new Lc4jPromptAssemblerDelegate(RagInstructionsTemplates.of(ragInstructions,
                ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE));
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
        return delegate.unsupportedLanguageResponse();
    }

    /**
     * Sandwich reminder text for this turn (scope reminder, then the Spec 061 language reminder),
     * or {@code null} when none applies (same contract as impl/spring-ai).
     * {@link #withTurnReminder(List, Set)} appends exactly this.
     */
    public String turnReminder(Set<String> disabledGuardrails) {
        return delegate.reminderFor(disabledGuardrails);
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
        return delegate.systemPrompt(facts, retrievedContext, disabledGuardrails, experimentalGuardrail);
    }

    /**
     * Spec 052 — renders a guardrail block as {@code TITLE:} followed by one {@code - rule} line
     * each (nothing when {@code rules} is missing or empty). Rendered by the LangChain4j
     * {@link RagInstructionsTemplates#ruleBlock(String, JsonNode)} template.
     */
    public static void appendRuleBlock(StringBuilder sb, String title, JsonNode rules) {
        sb.append(RagInstructionsTemplates.ruleBlock(title, rules));
    }

    /**
     * Spec 054 — renders the CAREER INDEX block for {@code jobs} (one line per position, most recent
     * first; nothing when {@code jobs} is null or empty). Rendered by the LangChain4j
     * {@link RagInstructionsTemplates#careerIndex} template.
     */
    public static void appendCareerIndex(StringBuilder sb, List<JobExperience> jobs) {
        sb.append(Lc4jPromptAssemblerDelegate.careerIndex(ProfilePromptFacts.CareerPosition.fromJobs(jobs)));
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
        return delegate.withTurnReminder(history, disabledGuardrails);
    }
}
