package com.interviewme.aichat.springai.prompt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.template.st.StTemplateRenderer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 S-040 — the template layer behind the system prompt. The byte-level snapshot is
 * {@code SystemPromptGoldenTest} (backend contract); this pins WHY the templates render
 * through {@link LiteralTemplateRenderer} and not Spring AI's default
 * {@link StTemplateRenderer}, and that values are copied verbatim. Synthetic data only.
 */
class RagInstructionsTemplatesTest {

    private static final StTemplateRenderer ST = StTemplateRenderer.builder().build();

    @Test
    void stDropsCarriageReturnsOfAValue() {
        assertThat(ST.apply("A: {x}|", Map.of("x", "l1\r\nl2"))).isEqualTo("A: l1\nl2|");
        assertThat(LiteralTemplateRenderer.INSTANCE.apply("A: {x}|", Map.of("x", "l1\r\nl2"))).isEqualTo("A: l1\r\nl2|");
    }

    @Test
    void stDropsTheNewlineOfALineWhoseOnlyExpressionIsEmpty() {
        assertThat(ST.apply("A:\n{x}\nB", Map.of("x", ""))).isEqualTo("A:\nB");
        assertThat(LiteralTemplateRenderer.INSTANCE.apply("A:\n{x}\nB", Map.of("x", ""))).isEqualTo("A:\n\nB");
    }

    @Test
    void stReindentsMultiLineValues() {
        assertThat(ST.apply("  {x}|", Map.of("x", "l1\nl2"))).isEqualTo("  l1\n  l2|");
        assertThat(LiteralTemplateRenderer.INSTANCE.apply("  {x}|", Map.of("x", "l1\nl2"))).isEqualTo("  l1\nl2|");
    }

    @Test
    void valuesAreNeverReinterpreted() {
        String hostile = "{ } {{x}} <x> ${y} %s {0} {other} \\n";
        Map<String, Object> vars = new HashMap<>();
        vars.put("x", hostile);
        vars.put("other", "MUST-NOT-LEAK");
        assertThat(LiteralTemplateRenderer.INSTANCE.apply("[{x}]", vars)).isEqualTo("[" + hostile + "]");
    }

    @Test
    void nullValueRendersLikeStringBuilderAppend() {
        Map<String, Object> vars = new HashMap<>();
        vars.put("x", null);
        assertThat(LiteralTemplateRenderer.INSTANCE.apply("a{x}b", vars)).isEqualTo("anullb");
    }

    @Test
    void missingVariableIsAProgrammingError() {
        assertThatThrownBy(() -> LiteralTemplateRenderer.INSTANCE.apply("{a}{b}", Map.of("a", "1")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("'b'");
    }

    @Test
    void systemPromptTemplateComposesTheBlocksInOrder() {
        Map<String, Object> slots = new HashMap<>();
        for (String name : LiteralTemplateRenderer.placeholders(RagInstructionsTemplates.SYSTEM_PROMPT.getTemplate())) {
            slots.put(name, "<" + name + ">");
        }
        Message message = RagInstructionsTemplates.SYSTEM_PROMPT.createMessage(slots);
        assertThat(message).isInstanceOf(SystemMessage.class);
        assertThat(message.getText()).isEqualTo("<role><profile><careerIndex><instructions><guardrails><additionalRules>"
                + "<context><finalScopeCheck><evidenceAnchoring><candidateRepresentation><conversationIntegrity>"
                + "<languagePolicy><experimental>");
    }

    @Test
    void delegateCopiesContextAndCandidateFieldsVerbatim() throws Exception {
        JsonNode json = new ObjectMapper().readTree("""
                {"role":{"description":"Assistant for {name}","expertise":["Kafka","Java"]},
                 "instructions":{"core":"c","context_usage":"u","language":{"rule":"l"}},
                 "guardrails":{"scope":"s","off_topic_response":"redirect","scope_enforcement":"e",
                               "scope_examples":["ex {1}"]}}
                """);
        String context = "--- PROJECT ---\r\nTemplating notes: { } {{x}} <x> ${y}\n";
        SpringAiPromptAssemblerDelegate.Candidate alpha = new SpringAiPromptAssemblerDelegate.Candidate(
                "Candidate Alpha", "Engineer {x}", null, "  ", List.of("en", "pt"));

        String prompt = SpringAiPromptAssemblerDelegate.systemPrompt(json, alpha, context, Set.of(), "  Be brief.  ");

        assertThat(prompt).startsWith("ROLE:\nAssistant for {name}\nAreas of expertise: Kafka, Java.\n\n"
                + "CANDIDATE PROFILE:\n- Name: Candidate Alpha\n- Headline: Engineer {x}\n- Languages: en, pt\n\n");
        assertThat(prompt).contains("CONTEXT (use ALL of this data to answer questions):\n" + context
                + "\n\nFINAL SCOPE CHECK");
        assertThat(prompt).contains("Examples:\n- ex {1}\n");
        assertThat(prompt).endsWith("\nEXPERIMENTAL GUARDRAIL (evaluation):\nBe brief.\n");
    }

    @Test
    void spec052RuleBlocksRenderAfterTheScopeCheckAndBeforeTheExperimentalBlock() throws Exception {
        JsonNode json = new ObjectMapper().readTree("""
                {"guardrails":{"scope":"s","off_topic_response":"redirect","scope_enforcement":"e",
                               "evidence_anchoring":{"rules":["anchor {x}","no artifacts"]},
                               "candidate_representation":{"rules":["side <x>"]}}}
                """);
        SpringAiPromptAssemblerDelegate.Candidate alpha = new SpringAiPromptAssemblerDelegate.Candidate(
                "Candidate Alpha", null, null, null, null);

        String all = SpringAiPromptAssemblerDelegate.systemPrompt(json, alpha, "ctx", Set.of(), "Be brief.");
        assertThat(all).endsWith("- Off-topic response: redirect\n"
                + "\n\nEVIDENCE ANCHORING:\n- anchor {x}\n- no artifacts\n"
                + "\n\nCANDIDATE REPRESENTATION (whose side you are on):\n- side <x>\n"
                + "\nEXPERIMENTAL GUARDRAIL (evaluation):\nBe brief.\n");

        String v3Off = SpringAiPromptAssemblerDelegate.systemPrompt(json, alpha, "ctx",
                Set.of("candidateRepresentation"), null);
        assertThat(v3Off).endsWith("\n\nEVIDENCE ANCHORING:\n- anchor {x}\n- no artifacts\n")
                .doesNotContain("CANDIDATE REPRESENTATION");

        String v2Off = SpringAiPromptAssemblerDelegate.systemPrompt(json, alpha, "ctx",
                Set.of("evidenceAnchoring"), null);
        assertThat(v2Off).doesNotContain("EVIDENCE ANCHORING")
                .endsWith("\n\nCANDIDATE REPRESENTATION (whose side you are on):\n- side <x>\n");

        String noRules = SpringAiPromptAssemblerDelegate.systemPrompt(
                new ObjectMapper().readTree("{\"guardrails\":{\"evidence_anchoring\":{\"rules\":[]}}}"),
                alpha, "ctx", Set.of(), null);
        assertThat(noRules).doesNotContain("EVIDENCE ANCHORING").doesNotContain("CANDIDATE REPRESENTATION");
    }

    @Test
    void fallbackRulesUseTheFirstName() {
        String prompt = SpringAiPromptAssemblerDelegate.systemPrompt(null,
                new SpringAiPromptAssemblerDelegate.Candidate("Candidate Alpha", null, null, null, null),
                "ctx", null, null);
        assertThat(prompt).startsWith("CANDIDATE PROFILE:\n- Name: Candidate Alpha\n\nRULES:\n");
        assertThat(prompt).contains("- Focus on demonstrating Candidate's expertise");
        assertThat(prompt).endsWith("CONTEXT (use ALL of this data to answer questions):\nctx");
    }
}
