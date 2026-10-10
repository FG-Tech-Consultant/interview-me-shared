package com.interviewme.contract.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.common.dto.ai.LlmClient;
import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.job.AiJobDescriptionRequest;
import com.interviewme.dto.job.AiJobDescriptionResponse;
import com.interviewme.dto.linkedin.CreateDraftRequest;
import com.interviewme.dto.linkedin.DraftResponse;
import com.interviewme.dto.skill.SkillDto;
import com.interviewme.graph.GraphSkillSyncService;
import com.interviewme.graph.SkillExtractionService;
import com.interviewme.linkedin.dto.LinkedInLlmResult;
import com.interviewme.model.LinkedInDraft;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.repository.LinkedInDraftRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.service.SalarySuggestionService;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import com.interviewme.service.AiPromptResolverService;
import com.interviewme.service.JobPostingAiService;
import com.interviewme.service.LinkedInDraftService;
import com.interviewme.service.LinkedInPromptService;
import com.interviewme.service.LocaleResolverService;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 C-010 — PER-BRANCH fixture, backend half (owner on the impl branches:
 * WP-CALLERS). Feeds one raw model reply through each non-chat caller's real code path
 * (prompt → model → parsing → domain object) and returns the domain object the caller
 * produced. A {@code null} raw reply means "the LLM call failed".
 *
 * <p>The public API is part of the contract and must stay the same on every branch.
 *
 * <p>main: each service over a router / client mock that returns {@code raw}.
 */
public final class StructuredFixtures {

    public static final long TENANT_ID = 1L;
    public static final long USER_ID = 21L;
    public static final long PROFILE_ID = 11L;

    private StructuredFixtures() {
    }

    /** Salary suggestion for a synthetic "Backend / Senior / BR / Remote" request (bounds: BR max 200000). */
    public static SalarySuggestion salary(String raw) {
        ByokAwareLlmRouter byok = mock(ByokAwareLlmRouter.class);
        when(byok.userHasByok(anyLong(), anyLong())).thenReturn(false);
        SalarySuggestionService service = new SalarySuggestionService(router(raw), byok,
                Caffeine.newBuilder().maximumSize(10).build(), new IsoCurrency(),
                new SalaryBoundsValidator(Map.of("BR", 200_000, "default", 50_000)));
        return service.suggest(TENANT_ID, USER_ID, new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null));
    }

    /** AI job description for a synthetic "Backend Engineer" request (platform path, no BYOK). */
    public static AiJobDescriptionResponse jobPosting(String raw) {
        AiPromptResolverService prompts = mock(AiPromptResolverService.class);
        when(prompts.resolve(anyLong(), any())).thenReturn("You write job postings.");
        LocaleResolverService locales = mock(LocaleResolverService.class);
        when(locales.resolve(anyLong(), nullable(Long.class))).thenReturn("en");
        JobPostingAiService service = new JobPostingAiService(router(raw), mock(ByokAwareLlmRouter.class), prompts, locales);
        return service.generateJobDescription(TENANT_ID, null, new AiJobDescriptionRequest(
                "Backend Engineer", "SENIOR", "REMOTE", List.of("Java", "Kafka"), null,
                null, null, null, null, null, null, null, null, "en"));
    }

    /** Skills extracted from a synthetic text (no skill exists yet, so each one is created). */
    public static List<SkillDto> skills(String raw) {
        SkillRepository skills = mock(SkillRepository.class);
        when(skills.findByNameIgnoreCase(anyString())).thenReturn(Optional.empty());
        AtomicLong ids = new AtomicLong(500);
        when(skills.save(any(Skill.class))).thenAnswer(inv -> {
            Skill s = inv.getArgument(0);
            s.setId(ids.incrementAndGet());
            return s;
        });
        SkillExtractionService service = new SkillExtractionService(router(raw), skills, mock(GraphSkillSyncService.class));
        return service.extractAndSync(TENANT_ID, "Candidate Alpha builds Kafka streaming pipelines in Java.");
    }

    /** LinkedIn profile scoring result parsed from {@code raw}. */
    public static LinkedInLlmResult linkedInScore(String raw) {
        LinkedInPromptService service = new LinkedInPromptService(mock(AiPromptResolverService.class));
        return service.parseScoringResponse(new com.interviewme.common.dto.ai.LlmResponse(raw, 100, 5L));
    }

    /** LinkedIn inbox draft for a synthetic recruiter message (free tier). */
    public static DraftResponse linkedInDraft(String raw) {
        LinkedInDraftRepository drafts = mock(LinkedInDraftRepository.class);
        when(drafts.save(any(LinkedInDraft.class))).thenAnswer(inv -> {
            LinkedInDraft d = inv.getArgument(0);
            d.setId(700L);
            return d;
        });
        ProfileRepository profiles = mock(ProfileRepository.class);
        Profile profile = new Profile();
        profile.setId(PROFILE_ID);
        profile.setTenantId(TENANT_ID);
        when(profiles.findByIdAndTenantId(PROFILE_ID, TENANT_ID)).thenReturn(Optional.of(profile));
        FreeTierService freeTier = mock(FreeTierService.class);
        when(freeTier.tryConsumeFreeTier(anyLong(), any())).thenReturn(true);
        LlmClient client = mock(LlmClient.class);
        when(client.complete(any())).thenReturn(new com.interviewme.common.dto.ai.LlmResponse(raw, 100, 5L));

        LinkedInDraftService service = new LinkedInDraftService(drafts, profiles, client, freeTier,
                mock(CoinWalletService.class), new ObjectMapper());
        Long previous = TenantContext.getTenantId();
        TenantContext.setTenantId(TENANT_ID);
        try {
            return service.createDraft(PROFILE_ID, new CreateDraftRequest(
                    "Hi Candidate Alpha, acme-widgets is hiring a staff engineer. Interested?", "professional"));
        } finally {
            if (previous == null) TenantContext.clear();
            else TenantContext.setTenantId(previous);
        }
    }

    private static LlmRouterService router(String raw) {
        LlmRouterService router = mock(LlmRouterService.class);
        // SkillExtractionService uses the plain (un-audited) call, as before Spec 053.
        if (raw == null) {
            when(router.completeWithRequestAudited(nullable(Long.class), nullable(Long.class), nullable(String.class),
                    nullable(String.class), nullable(String.class), nullable(String.class), any()))
                    .thenThrow(new LlmUnavailableException("AI service temporarily unavailable"));
            when(router.completeWithRequest(nullable(Long.class), nullable(String.class), any()))
                    .thenThrow(new LlmUnavailableException("AI service temporarily unavailable"));
        } else {
            LlmCompletionResult result = new LlmCompletionResult(
                    new LlmRequest("system", List.of(), 800, 0.3),
                    new LlmResponse(raw, 100, 20, 120, "contract", "contract-model", 5L),
                    LlmSource.PLATFORM_PROXY);
            when(router.completeWithRequestAudited(nullable(Long.class), nullable(Long.class), nullable(String.class),
                    nullable(String.class), nullable(String.class), nullable(String.class), any()))
                    .thenReturn(result);
            when(router.completeWithRequest(nullable(Long.class), nullable(String.class), any()))
                    .thenReturn(result);
        }
        return router;
    }
}
