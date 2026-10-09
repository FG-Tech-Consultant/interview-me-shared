package com.interviewme.aichat.springai.prompt;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.chat.prompt.PromptTemplate;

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
 * {@code --- BEYOND_WORK ---} block, and the experimental guardrail appended last. The output
 * is byte-identical to main's (pinned by {@code SystemPromptGoldenTest}).
 *
 * <p>Stateless and thread-safe.
 */
public final class SpringAiPromptAssemblerDelegate {

    /** The candidate fields the prompt renders (a framework-neutral copy of {@code ProfilePromptFacts}). */
    public record Candidate(String fullName, String headline, String summary, String location,
                            List<String> languages) {
        public Candidate {
            languages = languages == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(languages));
        }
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
        // Same evaluation order as main: the first name is computed up front (NPE on a null
        // full name, as before), and only used by the fallback rules.
        String firstName = candidate.fullName().split(" ")[0];
        Predicate<String> isOn = key -> disabled == null || !disabled.contains(key);

        Map<String, Object> slots = new HashMap<>();
        slots.put("role", isOn.test("role") && instructions != null ? role(instructions) : "");
        slots.put("profile", profile(candidate));
        if (instructions != null) {
            slots.put("instructions", isOn.test("instructions") ? instructions(instructions) : "");
            slots.put("guardrails", guardrails(instructions, retrievedContext, isOn));
        } else {
            slots.put("instructions", "");
            slots.put("guardrails", render(FALLBACK_RULES, "firstName", firstName));
        }
        slots.put("additionalRules", additionalRules(isOn));
        slots.put("context", render(CONTEXT, "context", retrievedContext));
        slots.put("finalScopeCheck", instructions != null && isOn.test("scope") && isOn.test("offTopic")
                ? finalScopeCheck(instructions) : "");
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

    private static String instructions(JsonNode json) {
        Map<String, Object> v = new HashMap<>();
        v.put("core", json.at("/instructions/core").asText());
        v.put("contextUsage", json.at("/instructions/context_usage").asText());
        v.put("languageRule", json.at("/instructions/language/rule").asText());
        return INSTRUCTIONS.render(v);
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
