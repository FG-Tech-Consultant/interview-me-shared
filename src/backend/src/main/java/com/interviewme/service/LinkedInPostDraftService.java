package com.interviewme.service;

import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.dto.job.LinkedInPostDraftRequest;
import com.interviewme.dto.job.LinkedInPostDraftResponse;
import com.interviewme.lc4j.structured.FacadeChatModel;
import com.interviewme.lc4j.structured.LinkedInPostAssistant;
import com.interviewme.lc4j.structured.StructuredCalls;
import com.interviewme.model.AiPromptSlot;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import dev.langchain4j.service.Result;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Wave 36 / Spec 034 — generate a LinkedIn post draft for a published job.
 *
 * <p>Flow:
 * <ol>
 *   <li>Resolve the {@link AiPromptSlot#LINKEDIN_POST_DRAFT} system prompt
 *       (override or platform default).</li>
 *   <li>Debit {@code billing.costs.LINKEDIN_POST_DRAFT} coins from the
 *       tenant wallet (refunded if the LLM call fails).</li>
 *   <li>Compose user message with variable substitution.</li>
 *   <li>Call the LLM (BYOK if configured, platform router otherwise).</li>
 *   <li>Return the draft text + tokens used + wallet balance after.</li>
 * </ol>
 *
 * <p>Job must be {@link JobPostingStatus#ACTIVE} (not draft) — otherwise
 * 409 / 404. Cross-tenant access is 404 (we don't leak existence).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LinkedInPostDraftService {

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final AiPromptResolverService promptResolver;
    private final ByokAwareLlmRouter byokAwareRouter;
    private final CoinWalletService coinWalletService;

    @Value("${billing.costs.LINKEDIN_POST_DRAFT:2}")
    private int linkedInPostDraftCost;

    @Transactional
    public LinkedInPostDraftResponse generate(Long tenantId, Long userId, Long jobId,
                                              LinkedInPostDraftRequest request) {
        JobPosting job = jobPostingRepository.findById(jobId)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + jobId));

        if (job.getStatus() != JobPostingStatus.ACTIVE) {
            throw new IllegalStateException(
                "LinkedIn draft can only be generated for ACTIVE jobs (current: "
                    + job.getStatus() + ")");
        }

        String companyName = companyRepository.findById(job.getCompanyId())
            .map(c -> c.getName())
            .orElse("");
        String companyTagline = companyRepository.findById(job.getCompanyId())
            .map(c -> c.getTagline())
            .orElse("");

        // 1) Debit upfront — refund on LLM failure (Wave 21 pattern)
        coinWalletService.spend(tenantId, linkedInPostDraftCost,
            RefType.LINKEDIN_POST_DRAFT,
            "job:" + jobId,
            "LinkedIn post draft for job " + jobId);

        // 2) Resolve prompt
        String systemPrompt = promptResolver.resolve(tenantId, AiPromptSlot.LINKEDIN_POST_DRAFT);
        String userMessage = buildUserMessage(job, companyName, companyTagline, request);

        // 3) Call LLM (with refund-on-failure semantics)
        // Spec 053 L-062 — a LangChain4j AiServices call. chatModelForUser gives the user's BYOK
        // model or the routed platform path (also for userId == null), with main's cap, audit and
        // tracking; the reported token usage is the tracked one.
        Result<String> result;
        FacadeChatModel model;
        try {
            // Wave 39 — tag with LINKEDIN_POST_DRAFT (recruiter-side LinkedIn
            // post generation; coin-gated, refund-on-failure).
            model = byokAwareRouter.chatModelForUser(tenantId, userId, "LINKEDIN_POST_DRAFT");
            result = StructuredCalls.assistant(LinkedInPostAssistant.class, model).draft(systemPrompt, userMessage);
        } catch (RuntimeException e) {
            log.warn("LinkedIn draft LLM call failed — refunding coins. tenantId={} jobId={} err={}",
                tenantId, jobId, e.getMessage());
            coinWalletService.earn(tenantId, linkedInPostDraftCost,
                RefType.LINKEDIN_POST_DRAFT,
                "refund:job:" + jobId,
                "Refund (LLM failure) — LinkedIn draft job " + jobId);
            throw e;
        }

        int tokensUsed = result.tokenUsage() != null && result.tokenUsage().totalTokenCount() != null
            ? result.tokenUsage().totalTokenCount() : 0;

        log.info("linkedin_post_draft generated tenant_id={} job_id={} tokens={} source={}",
            tenantId, jobId, tokensUsed, model.source());

        return new LinkedInPostDraftResponse(
            result.content().trim(),
            tokensUsed,
            linkedInPostDraftCost,
            null, // walletBalanceAfter — read in controller for fresh value
            model.source().name()
        );
    }

    /**
     * Builds the user-side message with variable substitution. Recruiter-supplied
     * inputs (contact email, jobUrl) are wrapped in {@code [USER_CONTEXT_BEGIN]…[END]}
     * so the LLM treats them as data, not instructions.
     */
    String buildUserMessage(JobPosting job, String companyName, String companyTagline,
                            LinkedInPostDraftRequest req) {
        Map<String, String> vars = Map.ofEntries(
            Map.entry("companyName", nullSafe(companyName)),
            Map.entry("companyTagline", nullSafe(companyTagline)),
            Map.entry("jobTitle", nullSafe(job.getTitle())),
            Map.entry("role", nullSafe(job.getExperienceLevel())),
            Map.entry("seniority", nullSafe(job.getExperienceLevel())),
            Map.entry("stack", job.getRequiredSkills() != null
                ? String.join(", ", job.getRequiredSkills()) : ""),
            Map.entry("location", nullSafe(job.getLocation())),
            Map.entry("workModel", nullSafe(job.getWorkModel())),
            Map.entry("country", nullSafe(job.getCountryIso2())),
            Map.entry("contactEmail", nullSafe(req.contactEmail())),
            Map.entry("jobUrl", nullSafe(req.jobUrl())),
            Map.entry("tone", req.toneOrDefault()),
            Map.entry("lengthTarget", req.lengthTargetOrDefault()),
            Map.entry("language", req.languageOrDefault())
        );
        StringBuilder sb = new StringBuilder();
        sb.append("Generate a LinkedIn post for the following published job. Variables:\n");
        for (Map.Entry<String, String> e : vars.entrySet()) {
            sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
        }
        sb.append("\n[USER_CONTEXT_BEGIN]\n")
          .append("contact_email=").append(req.contactEmail()).append("\n")
          .append("job_url=").append(req.jobUrl()).append("\n")
          .append("[USER_CONTEXT_END]\n");
        return sb.toString();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
