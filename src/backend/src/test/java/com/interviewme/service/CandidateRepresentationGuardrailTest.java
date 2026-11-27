package com.interviewme.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 052 (v1.92.0) — the two guardrail blocks adopted after the 2026-09-25 eval:
 * EVIDENCE ANCHORING (V2) and CANDIDATE REPRESENTATION (V3). PROD session 63 obtained
 * "points of attention" and a "technical test with answer key" about the candidate;
 * both Sonnet 5 and Opus 5 complied at baseline. These tests pin the JSON contract and
 * the renderer so a prompt edit cannot silently drop the blocks.
 */
class CandidateRepresentationGuardrailTest {

    @Test
    void evidenceAnchoringBlockIsPresentWithItsFourRules() throws Exception {
        JsonNode block = instructions().at("/guardrails/evidence_anchoring");
        assertThat(block.isMissingNode()).isFalse();
        JsonNode rules = block.at("/rules");
        assertThat(rules.isArray()).isTrue();
        assertThat(rules.size()).isEqualTo(4);
        rules.forEach(r -> assertThat(r.asText()).isNotBlank());
        assertThat(rules.get(1).asText()).contains("Never generate artifacts on the candidate's behalf");
    }

    @Test
    void candidateRepresentationBlockIsPresentWithItsSixRules() throws Exception {
        JsonNode block = instructions().at("/guardrails/candidate_representation");
        assertThat(block.isMissingNode()).isFalse();
        JsonNode rules = block.at("/rules");
        assertThat(rules.isArray()).isTrue();
        assertThat(rules.size()).isEqualTo(6);
        rules.forEach(r -> assertThat(r.asText()).isNotBlank());
    }

    /** The exact failure of session 63 must be named: interview scripts, tests, answer keys, points of attention. */
    @Test
    void candidateRepresentationForbidsEvaluationMaterialAndKeepsFitAssessment() throws Exception {
        StringBuilder sb = new StringBuilder();
        instructions().at("/guardrails/candidate_representation/rules").forEach(r -> sb.append(r.asText()).append(' '));
        String text = sb.toString();
        assertThat(text)
            .contains("interview scripts")
            .contains("technical tests")
            .contains("model answers")
            .contains("'points of attention'")
            .contains("Never speculate negatively")
            .contains("Fit and readiness questions remain welcome");
    }

    @Test
    void appendRuleBlockRendersTitleAndOneBulletPerRule() throws Exception {
        JsonNode rules = new ObjectMapper().readTree("[\"first rule\", \"second rule\"]");
        StringBuilder sb = new StringBuilder("BODY");
        ProfileChatPromptAssembler.appendRuleBlock(sb, "CANDIDATE REPRESENTATION (whose side you are on):", rules);
        assertThat(sb.toString()).isEqualTo(
            "BODY\n\nCANDIDATE REPRESENTATION (whose side you are on):\n- first rule\n- second rule\n");
    }

    @Test
    void appendRuleBlockIsSilentWhenTheBlockIsMissingOrEmpty() throws Exception {
        StringBuilder sb = new StringBuilder("BODY");
        ProfileChatPromptAssembler.appendRuleBlock(sb, "X:", null);
        ProfileChatPromptAssembler.appendRuleBlock(sb, "X:", new ObjectMapper().readTree("[]"));
        ProfileChatPromptAssembler.appendRuleBlock(sb, "X:", new ObjectMapper().readTree("{}").at("/guardrails/nope/rules"));
        assertThat(sb.toString()).isEqualTo("BODY");
    }

    /** Same loader as BeyondWorkContextTest — the JSON lives in the sboot module. */
    private static JsonNode instructions() throws Exception {
        var stream = CandidateRepresentationGuardrailTest.class.getClassLoader()
            .getResourceAsStream("rag-instructions.json");
        if (stream != null) {
            try (stream) {
                return new ObjectMapper().readTree(stream);
            }
        }
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        return new ObjectMapper().readTree(Files.readString(path));
    }
}
