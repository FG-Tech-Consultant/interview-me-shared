package com.interviewme.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.common.exception.ProfileNotFoundException;
import com.interviewme.common.exception.ValidationException;
import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.linkedin.CreateDraftRequest;
import com.interviewme.dto.linkedin.DraftPageResponse;
import com.interviewme.dto.linkedin.DraftResponse;
import com.interviewme.lc4j.structured.LinkedInAssistant;
import com.interviewme.lc4j.structured.StructuredCalls;
import com.interviewme.mapper.LinkedInDraftMapper;
import com.interviewme.model.DraftCategory;
import com.interviewme.model.DraftStatus;
import com.interviewme.model.LinkedInDraft;
import com.interviewme.repository.LinkedInDraftRepository;
import com.interviewme.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
@Slf4j
public class LinkedInDraftService {

    private final LinkedInDraftRepository draftRepository;
    private final ProfileRepository profileRepository;
    private final LinkedInAssistant linkedInAssistant;
    private final FreeTierService freeTierService;
    private final CoinWalletService coinWalletService;
    private final ObjectMapper objectMapper;

    @Value("${billing.costs.LINKEDIN_DRAFT:3}")
    private int draftCost;

    private static final int MAX_RETRIES = 3;
    private static final long[] RETRY_DELAYS_MS = {2000, 4000, 8000};

    @Transactional
    public DraftResponse createDraft(Long profileId, CreateDraftRequest request) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Creating LinkedIn draft for profileId={}, tenantId={}", profileId, tenantId);

        profileRepository.findByIdAndTenantId(profileId, tenantId)
            .orElseThrow(() -> new ProfileNotFoundException(profileId));

        // Handle billing: free tier first, then coins
        boolean usedFreeTier = freeTierService.tryConsumeFreeTier(tenantId, FeatureType.LINKEDIN_DRAFT);
        if (!usedFreeTier) {
            log.info("Free tier exhausted for LinkedIn drafts, spending {} coins for tenantId={}", draftCost, tenantId);
            coinWalletService.spend(tenantId, draftCost, RefType.LINKEDIN_DRAFT,
                "linkedin-draft-" + System.currentTimeMillis(),
                "LinkedIn inbox draft generation");
        }

        // Build prompt and call LLM
        // Spec 053 L-063 — LinkedInAssistant.draft returns the (category, reply) record; a reply
        // LangChain4j cannot map is parsed by main's rules (raw text kept as the reply, OTHER).
        String tone = request.tone() != null ? request.tone() : "professional";
        String prompt = buildDraftPrompt(request.originalMessage(), tone);
        Draft parsed = callLlmWithRetry(prompt);
        DraftCategory category = parsed.category();
        String suggestedReply = parsed.suggestedReply();

        // Save draft
        LinkedInDraft draft = new LinkedInDraft();
        draft.setTenantId(tenantId);
        draft.setProfileId(profileId);
        draft.setOriginalMessage(request.originalMessage());
        draft.setCategory(category);
        draft.setSuggestedReply(suggestedReply);
        draft.setTone(tone);
        draft.setStatus(DraftStatus.DRAFT);

        LinkedInDraft saved = draftRepository.save(draft);
        log.info("LinkedIn draft created with id={}, category={}", saved.getId(), category);

        return LinkedInDraftMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public DraftPageResponse listDrafts(Long profileId, int page, int size) {
        log.debug("Fetching drafts for profileId={}, page={}, size={}", profileId, page, size);

        Page<LinkedInDraft> drafts = draftRepository
            .findByProfileIdAndDeletedAtIsNullOrderByCreatedAtDesc(profileId, PageRequest.of(page, Math.min(size, 50)));

        return LinkedInDraftMapper.toPageResponse(drafts);
    }

    @Transactional(readOnly = true)
    public DraftResponse getDraft(Long draftId) {
        log.debug("Fetching draft id={}", draftId);

        LinkedInDraft draft = draftRepository.findByIdAndDeletedAtIsNull(draftId)
            .orElseThrow(() -> new ValidationException("id", "Draft not found: " + draftId));

        return LinkedInDraftMapper.toResponse(draft);
    }

    @Transactional
    public void deleteDraft(Long draftId) {
        log.info("Soft deleting draft id={}", draftId);

        LinkedInDraft draft = draftRepository.findByIdAndDeletedAtIsNull(draftId)
            .orElseThrow(() -> new ValidationException("id", "Draft not found: " + draftId));

        draft.setDeletedAt(Instant.now());
        draftRepository.save(draft);
        log.info("Draft soft deleted: {}", draftId);
    }

    @Transactional
    public DraftResponse updateStatus(Long draftId, DraftStatus newStatus) {
        log.info("Updating draft id={} status to {}", draftId, newStatus);

        LinkedInDraft draft = draftRepository.findByIdAndDeletedAtIsNull(draftId)
            .orElseThrow(() -> new ValidationException("id", "Draft not found: " + draftId));

        draft.setStatus(newStatus);
        LinkedInDraft updated = draftRepository.save(draft);
        log.info("Draft status updated: id={}, status={}", draftId, newStatus);

        return LinkedInDraftMapper.toResponse(updated);
    }

    private String buildDraftPrompt(String originalMessage, String tone) {
        String prompt = """
            You are a LinkedIn messaging expert. Analyze the following LinkedIn message and:
            1. Categorize it as one of: RECRUITER, AGENCY, FOUNDER, SPAM, OTHER
            2. Generate a professional reply draft

            Tone preference: %s

            LinkedIn Message:
            ---
            %s
            ---

            Respond with ONLY a JSON object in this exact format (no markdown, no code blocks):
            {
              "category": "<RECRUITER|AGENCY|FOUNDER|SPAM|OTHER>",
              "suggestedReply": "<your draft reply>"
            }

            Guidelines for the reply:
            - Keep it concise (2-4 sentences)
            - Be polite and professional
            - If SPAM, write a brief polite decline
            - If RECRUITER/AGENCY, express interest and ask for more details about the role
            - If FOUNDER, express interest and ask about the opportunity
            - Match the requested tone (%s)
            """.formatted(tone, originalMessage, tone);

        return prompt;
    }

    /** Main's manual 3-try loop; an unparseable reply is not a failure (it is not retried). */
    private Draft callLlmWithRetry(String prompt) {
        Exception lastException = null;

        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            try {
                return StructuredCalls.parseOrFallback(
                    () -> fromReply(linkedInAssistant.draft(prompt)),
                    this::parseRawDraft);
            } catch (Exception e) {
                lastException = e;
                log.warn("LLM call attempt {}/{} failed: {}", attempt + 1, MAX_RETRIES, e.getMessage());

                if (attempt < MAX_RETRIES - 1) {
                    try {
                        Thread.sleep(RETRY_DELAYS_MS[attempt]);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException("Interrupted during LLM retry", ie);
                    }
                }
            }
        }

        throw new RuntimeException("LLM call failed after " + MAX_RETRIES + " attempts", lastException);
    }

    /** The parsed draft: category + reply text. */
    record Draft(DraftCategory category, String suggestedReply) {
    }

    /** Main's field rules over the framework-parsed record; no reply field → main's raw-text rules. */
    private Draft fromReply(LinkedInAssistant.DraftReply reply) {
        if (reply == null || reply.suggestedReply() == null) {
            return parseRawDraft(StructuredCalls.lastReply());
        }
        return new Draft(toCategory(reply.category() != null ? reply.category() : "OTHER"), reply.suggestedReply());
    }

    /** Main's parser over the raw reply: JSON → (category, suggestedReply), anything else → (OTHER, raw). */
    Draft parseRawDraft(String raw) {
        DraftCategory category = DraftCategory.OTHER;
        String suggestedReply = raw;
        try {
            JsonNode root = objectMapper.readTree(cleanJsonResponse(raw));
            category = toCategory(root.path("category").asText("OTHER"));
            suggestedReply = root.path("suggestedReply").asText(raw);
        } catch (JsonProcessingException e) {
            log.warn("Failed to parse LLM draft response as JSON, using raw content", e);
        }
        return new Draft(category, suggestedReply);
    }

    private static DraftCategory toCategory(String categoryStr) {
        if (categoryStr == null) {
            return DraftCategory.OTHER;
        }
        try {
            return DraftCategory.valueOf(categoryStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            return DraftCategory.OTHER;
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
}
