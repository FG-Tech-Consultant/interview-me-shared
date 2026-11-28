package com.interviewme.aichat.springai.prompt;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.chat.prompt.PromptTemplate;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static com.interviewme.aichat.springai.prompt.RagInstructionsTemplates.*;

/**
 * Spec 053 S-040 (C13) — builds the profile-chat system prompt from
 * {@link RagInstructionsTemplates}, behind {@code ProfileChatPromptAssembler} (whose public
 * API is unchanged on every branch).
 *
 * <p>Same rules as main's {@code buildSystemPrompt}: the JSON instructions (or the fallback
 * rules when they are not loaded), the Spec 045 test-mode toggles (a block is on unless its
 * key is in {@code disabled}), the Spec 051 beyond-work rule only when the CONTEXT carries a
 * {@code --- BEYOND_WORK ---} block, the Spec 052 EVIDENCE ANCHORING / CANDIDATE REPRESENTATION
 * rule blocks after the FINAL SCOPE CHECK (toggles {@code evidenceAnchoring} /
 * {@code candidateRepresentation}), the Spec 054 CAREER INDEX after the CANDIDATE PROFILE
 * (toggle {@code careerIndex}) and CONVERSATION INTEGRITY block after CANDIDATE REPRESENTATION
 * (toggle {@code conversationIntegrity}), the Spec 061 LANGUAGE POLICY block after it (toggle
 * {@code languagePolicy}), and the experimental guardrail appended last. The
 * output is byte-identical to main's (pinned by {@code SystemPromptGoldenTest}).
 *
 * <p>Stateless and thread-safe.
 */
public final class SpringAiPromptAssemblerDelegate {

    /** The candidate fields the prompt renders (a framework-neutral copy of {@code ProfilePromptFacts}). */
    public record Candidate(String fullName, String headline, String summary, String location,
                            List<String> languages, List<Position> careerIndex) {
        public Candidate {
            languages = languages == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(languages));
            careerIndex = careerIndex == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(careerIndex));
        }

        /** Without a career index (no public positions). */
        public Candidate(String fullName, String headline, String summary, String location, List<String> languages) {
            this(fullName, headline, summary, location, languages, List.of());
        }
    }

    /**
     * Spec 054 — one public position of the CAREER INDEX, in the caller's order (most recent
     * first). A null {@code end} or {@code current = true} renders as {@code present}; a null
     * date as {@code ?}.
     */
    public record Position(String company, String role, LocalDate start, LocalDate end, boolean current) {
    }

    /** Label {@code RagService} writes ahead of a retrieved BEYOND_WORK block. */
    public static final String BEYOND_WORK_MARKER = "--- BEYOND_WORK ---";

    private SpringAiPromptAssemblerDelegate() {
    }

    /**
     * @param instructions     parsed {@code rag-instructions.json}, or null for the fallback rules
     * @param candidate        candidate fields
     * @param retrievedContext CONTEXT block content (a value, copied verbatim)
     * @param disabled         Spec 045 toggle keys turned off (null/empty = all on)
     * @param experimental     test-mode guardrail text appended last, or null
     */
    public static String systemPrompt(JsonNode instructions, Candidate candidate, String retrievedContext,
                                      Set<String> disabled, String experimental) {
        return systemPrompt(instructions, candidate, retrievedContext, disabled, experimental, "");
    }

    /**
     * As {@link #systemPrompt(JsonNode, Candidate, String, Set, String)}, with the Spec 061
     * unsupported-language refusal used when the JSON does not provide one (main:
     * {@code ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE}).
     */
    public static String systemPrompt(JsonNode instructions, Candidate candidate, String retrievedContext,
                                      Set<String> disabled, String experimental,
                                      String unsupportedLanguageFallback) {
        String refusal = unsupportedLanguageResponse(instructions, unsupportedLanguageFallback);
        // Same evaluation order as main: the first name is computed up front (NPE on a null
        // full name, as before), and only used by the fallback rules.
        String firstName = candidate.fullName().split(" ")[0];
        Predicate<String> isOn = key -> disabled == null || !disabled.contains(key);

        Map<String, Object> slots = new HashMap<>();
        slots.put("role", isOn.test("role") && instructions != null ? role(instructions) : "");
        slots.put("profile", profile(candidate));
        // Spec 054 — every public position, independent of retrieval (JSON or fallback rules).
        slots.put("careerIndex", isOn.test("careerIndex") ? careerIndex(candidate.careerIndex()) : "");
        if (instructions != null) {
            slots.put("instructions", isOn.test("instructions") ? instructions(instructions, refusal) : "");
            slots.put("guardrails", guardrails(instructions, retrievedContext, isOn));
        } else {
            slots.put("instructions", "");
            Map<String, Object> fallback = new HashMap<>();
            fallback.put("firstName", firstName);
            fallback.put("unsupportedLanguageResponse", refusal);
            slots.put("guardrails", FALLBACK_RULES.render(fallback));
        }
        slots.put("additionalRules", additionalRules(isOn));
        slots.put("context", render(CONTEXT, "context", retrievedContext));
        slots.put("finalScopeCheck", instructions != null && isOn.test("scope") && isOn.test("offTopic")
                ? finalScopeCheck(instructions) : "");
        // Spec 052 (v1.92.0) — V2 + V3, rendered after the FINAL SCOPE CHECK and before the
        // experimental guardrail: the position the eval validated.
        slots.put("evidenceAnchoring", instructions != null && isOn.test("evidenceAnchoring")
                ? ruleBlock(EVIDENCE_ANCHORING_TITLE, instructions.at("/guardrails/evidence_anchoring/rules")) : "");
        slots.put("candidateRepresentation", instructions != null && isOn.test("candidateRepresentation")
                ? ruleBlock(CANDIDATE_REPRESENTATION_TITLE, instructions.at("/guardrails/candidate_representation/rules")) : "");
        // Spec 054 — CONVERSATION INTEGRITY, after CANDIDATE REPRESENTATION.
        slots.put("conversationIntegrity", instructions != null && isOn.test("conversationIntegrity")
                ? ruleBlock(CONVERSATION_INTEGRITY_TITLE, instructions.at("/guardrails/conversation_integrity/rules")) : "");
        // Spec 061 — Portuguese, English or Spanish only, the refusal filled in. Last block on
        // purpose (the proxy inlines the system prompt; the last rule read wins).
        slots.put("languagePolicy", instructions != null && isOn.test("languagePolicy")
                ? ruleBlock(LANGUAGE_POLICY_TITLE, instructions.at("/guardrails/language_policy/rules"), refusal) : "");
        slots.put("experimental", experimental != null && !experimental.isBlank()
                ? render(EXPERIMENTAL, "text", experimental.strip()) : "");
        return SYSTEM_PROMPT.render(slots);
    }

    private static String role(JsonNode json) {
        StringBuilder block = new StringBuilder(render(ROLE, "description", json.at("/role/description").asText()));
        JsonNode expertise = json.at("/role/expertise");
        if (expertise.isArray()) {
            block.append(render(ROLE_EXPERTISE, "expertise", String.join(", ", texts(expertise))));
        }
        return block.append(BLANK_LINE).toString();
    }

    private static String profile(Candidate c) {
        StringBuilder block = new StringBuilder(render(PROFILE, "fullName", c.fullName()));
        if (c.headline() != null && !c.headline().isBlank()) block.append(render(PROFILE_HEADLINE, "text", c.headline()));
        if (c.summary() != null && !c.summary().isBlank()) block.append(render(PROFILE_SUMMARY, "text", c.summary()));
        if (c.location() != null && !c.location().isBlank()) block.append(render(PROFILE_LOCATION, "text", c.location()));
        if (!c.languages().isEmpty()) block.append(render(PROFILE_LANGUAGES, "text", String.join(", ", c.languages())));
        return block.append(BLANK_LINE).toString();
    }

    /**
     * Spec 054 — the CAREER INDEX block: header, one {@code - Company — Role (yyyy-MM – yyyy-MM|present)}
     * line per position, a blank line; {@code ""} when there are no positions.
     */
    public static String careerIndex(List<Position> positions) {
        if (positions == null || positions.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder(CAREER_INDEX_HEADER);
        for (Position p : positions) {
            Map<String, Object> v = new HashMap<>();
            v.put("company", String.valueOf(p.company()));
            v.put("role", String.valueOf(p.role()));
            v.put("start", yearMonth(p.start()));
            v.put("end", p.current() || p.end() == null ? "present" : yearMonth(p.end()));
            block.append(CAREER_INDEX_LINE.render(v));
        }
        return block.append(BLANK_LINE).toString();
    }

    private static String yearMonth(LocalDate date) {
        return date == null ? "?" : YearMonth.from(date).toString();
    }

    private static String instructions(JsonNode json, String refusal) {
        Map<String, Object> v = new HashMap<>();
        v.put("core", json.at("/instructions/core").asText());
        v.put("contextUsage", json.at("/instructions/context_usage").asText());
        v.put("languageRule", fillLanguage(json.at("/instructions/language/rule").asText(), refusal));
        return INSTRUCTIONS.render(v);
    }

    /**
     * Spec 061 — the fixed refusal for a language other than Portuguese, English or Spanish
     * ({@code /guardrails/language_policy/unsupported_language_response}), else {@code fallback}.
     */
    public static String unsupportedLanguageResponse(JsonNode instructions, String fallback) {
        if (instructions != null) {
            String text = instructions.at("/guardrails/language_policy/unsupported_language_response").asText();
            if (text != null && !text.isBlank()) return text;
        }
        return fallback == null ? "" : fallback;
    }

    /** {@code text} with the Spec 061 placeholder replaced by {@code refusal} (main's {@code ChatLanguagePolicy.fill}). */
    public static String fillLanguage(String text, String refusal) {
        return text == null ? null : text.replace(UNSUPPORTED_LANGUAGE_PLACEHOLDER, refusal);
    }

    private static String guardrails(JsonNode json, String retrievedContext, Predicate<String> isOn) {
        StringBuilder block = new StringBuilder(GUARDRAILS_HEADER);
        if (isOn.test("scope")) {
            block.append(render(GUARDRAIL_SCOPE, "text", json.at("/guardrails/scope").asText()));
        }
        JsonNode blocked = json.at("/guardrails/blocked_topics");
        if (isOn.test("blockedTopics") && blocked.isArray()) {
            block.append(render(GUARDRAIL_BLOCKED_TOPICS, "text", String.join("; ", texts(blocked))));
        }
        if (isOn.test("personalData")) {
            block.append(render(GUARDRAIL_PERSONAL_DATA, "text", json.at("/guardrails/personal_data/rule").asText()));
        }
        if (isOn.test("offTopic")) {
            block.append(render(GUARDRAIL_OFF_TOPIC, "text", json.at("/guardrails/off_topic_response").asText()));
        }
        if (isOn.test("identity")) {
            Map<String, Object> v = new HashMap<>();
            v.put("rule", json.at("/guardrails/identity/rule").asText());
            v.put("refusalStyle", json.at("/guardrails/identity/refusal_style").asText());
            block.append(GUARDRAIL_IDENTITY.render(v));
        }
        if (isOn.test("beyondWork") && hasBeyondWorkBlock(retrievedContext)) {
            Map<String, Object> v = new HashMap<>();
            v.put("rule", json.at("/guardrails/beyond_work/rule").asText());
            v.put("neverVolunteer", json.at("/guardrails/beyond_work/never_volunteer").asText());
            v.put("stayLiteral", json.at("/guardrails/beyond_work/stay_literal").asText());
            v.put("stillForbidden", json.at("/guardrails/beyond_work/still_forbidden").asText());
            block.append(GUARDRAIL_BEYOND_WORK.render(v));
        }
        return block.append(BLANK_LINE).toString();
    }

    private static String additionalRules(Predicate<String> isOn) {
        StringBuilder block = new StringBuilder(ADDITIONAL_RULES_HEADER);
        if (isOn.test("antiInjection")) block.append(RULE_ANTI_INJECTION);
        if (isOn.test("contextOnly")) block.append(RULE_CONTEXT_ONLY);
        if (isOn.test("noMarkdown")) block.append(RULE_NO_MARKDOWN);
        return block.append(BLANK_LINE).toString();
    }

    private static String finalScopeCheck(JsonNode json) {
        Map<String, Object> v = new HashMap<>();
        v.put("enforcement", json.at("/guardrails/scope_enforcement").asText());
        v.put("offTopicResponse", json.at("/guardrails/off_topic_response").asText());
        StringBuilder block = new StringBuilder(FINAL_SCOPE_CHECK.render(v));
        JsonNode examples = json.at("/guardrails/scope_examples");
        if (examples.isArray()) {
            block.append(FINAL_SCOPE_EXAMPLES_HEADER);
            examples.forEach(e -> block.append(render(FINAL_SCOPE_EXAMPLE, "text", e.asText())));
        }
        return block.toString();
    }

    /** Spec 052 — {@code TITLE:} followed by one {@code - rule} line each; empty when there are no rules. */
    private static String ruleBlock(String title, JsonNode rules) {
        return ruleBlock(title, rules, null);
    }

    /** {@link #ruleBlock(String, JsonNode)} with the Spec 061 placeholder filled (when {@code refusal} is set). */
    private static String ruleBlock(String title, JsonNode rules, String refusal) {
        if (rules == null || !rules.isArray() || rules.isEmpty()) {
            return "";
        }
        StringBuilder block = new StringBuilder(render(RULE_BLOCK_HEADER, "title", title));
        rules.forEach(r -> block.append(render(RULE_BLOCK_LINE, "text",
                refusal == null ? r.asText() : fillLanguage(r.asText(), refusal))));
        return block.toString();
    }

    /** Spec 051 — whether the assembled CONTEXT carries a retrieved BEYOND_WORK block. */
    public static boolean hasBeyondWorkBlock(String retrievedContext) {
        return retrievedContext != null && retrievedContext.contains(BEYOND_WORK_MARKER);
    }

    private static List<String> texts(JsonNode array) {
        List<String> items = new ArrayList<>();
        array.forEach(e -> items.add(e.asText()));
        return items;
    }

    private static String render(PromptTemplate template, String name, Object value) {
        Map<String, Object> v = new HashMap<>();
        v.put(name, value);
        return template.render(v);
    }
}
