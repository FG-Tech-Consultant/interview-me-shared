package com.interviewme.lc4j.chat;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.lc4j.prompt.RagInstructionsTemplates;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfilePromptFacts;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Spec 053 L-040 (C13) — composes the profile-chat system prompt from the LangChain4j
 * {@link RagInstructionsTemplates} blocks, in main's fixed order:
 * ROLE → PROFILE → CAREER INDEX → INSTRUCTIONS → GUARDRAILS (or the fallback RULES when the JSON is not
 * loaded) → ADDITIONAL RULES → CONTEXT → FINAL SCOPE CHECK → EVIDENCE ANCHORING →
 * CANDIDATE REPRESENTATION → CONVERSATION INTEGRITY → experimental block.
 *
 * <p>{@link ProfileChatPromptAssembler} keeps its public API and delegates here; the Spec 045
 * toggle logic lives only in this class, and {@code ProfileChatAssistant} receives the result as
 * its {@code {{systemPrompt}}} value.
 */
public final class Lc4jPromptAssemblerDelegate {

    private final RagInstructionsTemplates templates;

    public Lc4jPromptAssemblerDelegate(RagInstructionsTemplates templates) {
        this.templates = templates;
    }

    /** See {@link ProfileChatPromptAssembler#systemPrompt}. */
    public String systemPrompt(ProfilePromptFacts facts, String retrievedContext,
                               Set<String> disabledGuardrails, String experimentalGuardrail) {
        String firstName = facts.fullName().split(" ")[0];
        // Spec 045 — a block is included unless explicitly disabled (test mode only).
        Predicate<String> isOn = key -> disabledGuardrails == null || !disabledGuardrails.contains(key);
        boolean loaded = templates.loaded();

        StringBuilder sb = new StringBuilder();
        // The ROLE persona is itself a toggle ("role") for bare-model demos.
        if (isOn.test("role") && loaded) {
            sb.append(templates.role());
        }
        sb.append(templates.profile(facts.fullName(), facts.headline(), facts.summary(), facts.location(),
                facts.languages()));
        // Spec 054 — every public position, independent of retrieval (toggle "careerIndex"; also
        // rendered when the JSON is not loaded, as on main).
        if (isOn.test("careerIndex")) {
            sb.append(careerIndex(facts.careerIndex()));
        }
        if (loaded) {
            // "instructions" off also drops the language rule (bare demo).
            if (isOn.test("instructions")) {
                sb.append(templates.instructions());
            }
            sb.append(templates.guardrails(isOn, ProfileChatPromptAssembler.hasBeyondWorkBlock(retrievedContext)));
        } else {
            sb.append(templates.fallbackRules(firstName));
        }
        sb.append(templates.additionalRules(isOn));
        sb.append(templates.context(retrievedContext));
        // The last thing the model reads must be the scope gate (after the context, on purpose).
        if (loaded && isOn.test("scope") && isOn.test("offTopic")) {
            sb.append(templates.finalScopeCheck());
        }
        // Spec 052 (v1.92.0) — EVIDENCE ANCHORING (V2) + CANDIDATE REPRESENTATION (V3), rendered
        // LAST (the position the eval validated, where the experimental block also appends).
        // Each is a Spec 045 test-mode toggle like every other block.
        if (loaded) {
            if (isOn.test("evidenceAnchoring")) {
                sb.append(templates.evidenceAnchoring());
            }
            if (isOn.test("candidateRepresentation")) {
                sb.append(templates.candidateRepresentation());
            }
            // Spec 054 — partial context is not evidence of absence; the speaker is always a
            // visitor; visitor texts are not ours to edit.
            if (isOn.test("conversationIntegrity")) {
                sb.append(templates.conversationIntegrity());
            }
        }
        // Test-mode only: a candidate guardrail text appended AFTER everything else.
        if (experimentalGuardrail != null && !experimentalGuardrail.isBlank()) {
            sb.append(templates.experimental(experimentalGuardrail));
        }
        return sb.toString();
    }

    /** Spec 054 CAREER INDEX block for {@code positions} ({@code ""} when empty). */
    public static String careerIndex(List<ProfilePromptFacts.CareerPosition> positions) {
        if (positions == null || positions.isEmpty()) {
            return "";
        }
        return RagInstructionsTemplates.careerIndex(positions.stream()
                .map(p -> new RagInstructionsTemplates.CareerLine(p.company(), p.role(), p.start(), p.end()))
                .toList());
    }

    /**
     * See {@link ProfileChatPromptAssembler#withTurnReminder(List, Set)}: the reminder goes on the
     * LAST user message of the outgoing copy only, gated like the scope blocks it reinforces.
     */
    public List<LlmChatMessage> withTurnReminder(List<LlmChatMessage> history, Set<String> disabledGuardrails) {
        String reminder = reminderFor(disabledGuardrails);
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
        reinforced.set(lastUser, new LlmChatMessage(m.role(), templates.withTurnReminder(m.content(), reminder)));
        return reinforced;
    }

    /**
     * The sandwich reminder text to append for this turn, or {@code null} when none applies
     * (instructions not loaded, scope/offTopic disabled, or no reminder configured).
     */
    public String reminderFor(Set<String> disabledGuardrails) {
        Set<String> disabled = disabledGuardrails == null ? Set.of() : disabledGuardrails;
        if (!templates.loaded() || disabled.contains("scope") || disabled.contains("offTopic")) {
            return null;
        }
        String reminder = templates.turnReminderText();
        return reminder == null || reminder.isBlank() ? null : reminder;
    }

    /** {@code message} with the reminder appended (main's layout). */
    public String appendReminder(String message, String reminder) {
        return templates.withTurnReminder(message, reminder);
    }
}
