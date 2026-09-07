package com.interviewme.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.common.dto.ai.LlmRequest;
import com.interviewme.common.dto.ai.LlmResponse;
import com.interviewme.linkedin.dto.LinkedInLlmResult;
import com.interviewme.linkedin.model.ProfileSection;
import com.interviewme.model.AiPromptSlot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds LLM prompts for LinkedIn profile analysis and parses the responses.
 *
 * <p>The scoring prompt is now resolved via {@link AiPromptResolverService} using the
 * {@link AiPromptSlot#LINKEDIN_PROFILE_SCORER} slot, making it tenant-overridable through
 * the AI Prompts admin UI. The profile content is injected via the {{profileContent}}
 * placeholder defined in the slot default.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LinkedInPromptService {

    private final AiPromptResolverService promptResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LlmRequest buildScoringPrompt(Long tenantId, Map<ProfileSection, String> sections) {
        StringBuilder content = new StringBuilder();
        for (ProfileSection section : ProfileSection.values()) {
            String sectionContent = sections.getOrDefault(section, "");
            content.append("\n--- ").append(section.name()).append(" ---\n");
            if (sectionContent.isBlank()) {
                content.append("[Section not found or empty]\n");
            } else {
                content.append(sectionContent).append("\n");
            }
        }

        String template = promptResolver.resolve(tenantId, AiPromptSlot.LINKEDIN_PROFILE_SCORER);
        String prompt = template.replace("{{profileContent}}", content.toString());
        return new LlmRequest(prompt, "ANALYZE_LINKEDIN_PROFILE");
    }

    /** Backward-compat overload for callers that don't have tenantId readily available.
     *  Uses the platform-default prompt (no tenant override lookup). */
    public LlmRequest buildScoringPrompt(Map<ProfileSection, String> sections) {
        StringBuilder content = new StringBuilder();
        for (ProfileSection section : ProfileSection.values()) {
            String sectionContent = sections.getOrDefault(section, "");
            content.append("\n--- ").append(section.name()).append(" ---\n");
            if (sectionContent.isBlank()) {
                content.append("[Section not found or empty]\n");
            } else {
                content.append(sectionContent).append("\n");
            }
        }

        String template = AiPromptDefaults.defaultFor(AiPromptSlot.LINKEDIN_PROFILE_SCORER);
        String prompt = template.replace("{{profileContent}}", content.toString());
        return new LlmRequest(prompt, "ANALYZE_LINKEDIN_PROFILE");
    }

    public LlmRequest buildAdditionalSuggestionsPrompt(String sectionName, String rawContent,
                                                        List<String> existingSuggestions, int count) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a LinkedIn profile optimization expert.\n\n");
        prompt.append("Section: ").append(sectionName).append("\n");
        prompt.append("Current content:\n").append(rawContent != null ? rawContent : "[No content]").append("\n\n");

        if (existingSuggestions != null && !existingSuggestions.isEmpty()) {
            prompt.append("Existing suggestions (do NOT repeat these):\n");
            for (String s : existingSuggestions) {
                prompt.append("- ").append(s).append("\n");
            }
            prompt.append("\n");
        }

        prompt.append("Generate ").append(count).append(" NEW, concrete, actionable improvement suggestions for this section.\n");
        prompt.append("Each suggestion should be specific and different from existing ones.\n\n");
        prompt.append("""
                Respond with ONLY a JSON object in this exact format (no markdown, no code blocks):
                {
                  "suggestions": [
                    "<suggestion 1>",
                    "<suggestion 2>",
                    "<suggestion 3>"
                  ]
                }
                """);

        return new LlmRequest(prompt.toString(), "GENERATE_LINKEDIN_SUGGESTIONS");
    }

    public LinkedInLlmResult parseScoringResponse(LlmResponse response) {
        try {
            String content = cleanJsonResponse(response.content());
            JsonNode root = objectMapper.readTree(content);

            // Support both legacy format (overallScore) and new Module 30 format
            int overallScore;
            if (root.has("overallScore")) {
                overallScore = clampScore(root.path("overallScore").asInt(50));
            } else if (root.has("scores") && root.path("scores").has("overall")) {
                overallScore = clampScore((int) root.path("scores").path("overall").asDouble(50));
            } else {
                overallScore = 50;
            }

            List<LinkedInLlmResult.SectionResult> sectionResults = new ArrayList<>();

            JsonNode sectionsNode = root.path("sections");
            if (sectionsNode.isArray()) {
                for (JsonNode sectionNode : sectionsNode) {
                    sectionResults.add(new LinkedInLlmResult.SectionResult(
                            sectionNode.path("sectionName").asText("OTHER"),
                            clampScore(sectionNode.path("score").asInt(50)),
                            sectionNode.path("explanation").asText("No explanation available"),
                            sectionNode.path("suggestion").asText("No suggestion available")
                    ));
                }
            }

            // Ensure all sections are present
            for (ProfileSection section : ProfileSection.values()) {
                boolean found = sectionResults.stream()
                        .anyMatch(r -> r.sectionName().equals(section.name()));
                if (!found) {
                    sectionResults.add(new LinkedInLlmResult.SectionResult(
                            section.name(), 0, "Section not analyzed", "Add this section to your profile"
                    ));
                }
            }

            return new LinkedInLlmResult(overallScore, sectionResults);

        } catch (JsonProcessingException e) {
            log.error("Failed to parse LLM scoring response", e);
            return buildFallbackResult();
        }
    }

    public List<String> parseAdditionalSuggestions(LlmResponse response) {
        try {
            String content = cleanJsonResponse(response.content());
            JsonNode root = objectMapper.readTree(content);
            JsonNode suggestionsNode = root.path("suggestions");

            List<String> suggestions = new ArrayList<>();
            if (suggestionsNode.isArray()) {
                for (JsonNode node : suggestionsNode) {
                    suggestions.add(node.asText());
                }
            }
            return suggestions;

        } catch (JsonProcessingException e) {
            log.error("Failed to parse additional suggestions response", e);
            return List.of("Unable to generate suggestions at this time. Please try again.");
        }
    }

    private String cleanJsonResponse(String response) {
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

    private int clampScore(int score) {
        return Math.max(0, Math.min(100, score));
    }

    private LinkedInLlmResult buildFallbackResult() {
        List<LinkedInLlmResult.SectionResult> sections = new ArrayList<>();
        for (ProfileSection section : ProfileSection.values()) {
            sections.add(new LinkedInLlmResult.SectionResult(
                    section.name(), 0,
                    "Unable to analyze this section due to a processing error",
                    "Please try uploading your PDF again"
            ));
        }
        return new LinkedInLlmResult(0, sections);
    }
}
