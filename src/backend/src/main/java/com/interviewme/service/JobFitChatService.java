package com.interviewme.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.model.*;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.aichat.service.ChatSessionTokenCapService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.observability.TraceInfo;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.dto.job.JobFitChatRequest;
import com.interviewme.dto.job.JobFitChatResponse;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class JobFitChatService {

    private static final Pattern FIT_SCORE_PATTERN = Pattern.compile(
        "\\[FIT_SCORE:(\\d+)\\]");
    private static final Pattern MATCHED_SKILLS_PATTERN = Pattern.compile(
        "\\[MATCHED:([^]]*)]");
    private static final Pattern GAP_SKILLS_PATTERN = Pattern.compile(
        "\\[GAPS:([^]]*)]");
    private static final Pattern RECOMMENDATION_PATTERN = Pattern.compile(
        "\\[RECOMMENDATION:([^]]*)]");

    private final JobPostingRepository jobPostingRepository;
    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final LlmRouterService llmRouter;
    private final ByokAwareLlmRouter byokAwareRouter;
    private final AiProperties aiProperties;
    private final LocaleResolverService localeResolver;
    /** PM #7 Layer 3 — per-session token cap enforcement. */
    private final ChatSessionTokenCapService tokenCapService;
    /** impl/langfuse — one trace per fit-chat turn (replaces the LlmUsageContext scope). */
    private final LlmObservability observability;

    /** Public visitor entry point — no calling user, no BYOK. */
    @Transactional
    public JobFitChatResponse chat(String jobSlug, JobFitChatRequest request) {
        return chatInternal(jobSlug, request, null, null, false);
    }

    /**
     * Public visitor entry point with Accept-Language hint. Anonymous visitors
     * carry no profile.locale, so without the header they would fall through
     * to {@code company.locale} (often {@code en}) and the LLM would respond
     * in English even when the visitor's UI is Portuguese — Agent A locale fix.
     */
    @Transactional
    public JobFitChatResponse chat(String jobSlug, JobFitChatRequest request, String acceptLanguage) {
        return chatInternal(jobSlug, request, null, acceptLanguage, false);
    }

    /** Authenticated entry point — routes through user's BYOK if configured. */
    @Transactional
    public JobFitChatResponse chatForUser(String jobSlug, JobFitChatRequest request, Long userId) {
        return chatInternal(jobSlug, request, userId, null, false);
    }

    /** Authenticated entry point with Accept-Language fallback (used when profile.locale is blank). */
    @Transactional
    public JobFitChatResponse chatForUser(String jobSlug, JobFitChatRequest request, Long userId,
                                          String acceptLanguage) {
        return chatInternal(jobSlug, request, userId, acceptLanguage, false);
    }

    /**
     * Authenticated one-shot entry point — used by {@link JobFitFromProfileService}
     * when the candidate's full profile (skills + experience + summary) is fed
     * in a single user message. Tells the LLM to score immediately on the FIRST
     * response (the conversational "ask 2-3 follow-ups before scoring" rule
     * does not apply when we've already provided every signal we have).
     *
     * <p>Without this flag the LLM would respond conversationally on the first
     * turn (asking for years/role) and the candidate would see a chat reply
     * with {@code fitScore=null} — i.e. no badge — defeating the whole
     * "Test fit from profile" one-click promise.
     */
    @Transactional
    public JobFitChatResponse chatForUserImmediateScore(String jobSlug, JobFitChatRequest request,
                                                        Long userId, String acceptLanguage) {
        return chatInternal(jobSlug, request, userId, acceptLanguage, true);
    }

    /**
     * impl/langfuse — the turn is a Langfuse trace; every LLM call inside it (BYOK or
     * platform) nests as a generation. Session/tenant/turn are stamped inside, once known.
     * try-with-resources replaces main's open/clear of the {@code LlmUsageContext} thread-local.
     */
    private JobFitChatResponse chatInternal(String jobSlug, JobFitChatRequest request, Long userId,
                                            String acceptLanguage, boolean immediateScore) {
        try (ObservedSpan turn = observability.startTrace("job-fit-chat", TraceInfo.of("JOB", "job-fit"))) {
            turn.subject("user", userId).input(request.message());
            try {
                JobFitChatResponse response = chatInternalScoped(jobSlug, request, userId, acceptLanguage, immediateScore);
                turn.output(response.message());
                return response;
            } catch (RuntimeException e) {
                turn.error(e);
                throw e;
            }
        }
    }

    private JobFitChatResponse chatInternalScoped(String jobSlug, JobFitChatRequest request, Long userId,
                                                  String acceptLanguage, boolean immediateScore) {
        // 1. Find active job posting.
        //    Public job postings are globally readable: any candidate may run
        //    a fit assessment against a job from any tenant (the same row is
        //    served anonymously via /api/public/jobs/{slug}). Use the
        //    cross-tenant lookup so the Hibernate tenantFilter — enabled
        //    when the caller is authenticated under their OWN tenant —
        //    doesn't hide a job belonging to a different (recruiter) tenant.
        //    See Constitution Principle 18 + repository javadoc.
        JobPosting job = jobPostingRepository.findActiveBySlugAcrossTenants(
            jobSlug, JobPostingStatus.ACTIVE.name())
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + jobSlug));

        Long tenantId = job.getTenantId();

        // 2. Get or create session
        ChatSession session = getOrCreateSession(tenantId, job.getId(), request.sessionToken());

        // 3. Rate limit
        enforceRateLimit(session);

        // 3b. Per-session token cap (PM #7 Layer 3) — reject upfront
        //     when the session has already burned its 24h budget.
        tokenCapService.enforceBefore(session);

        // 4. Save user message
        saveMessage(session, ChatMessageRole.USER, request.message(), ChatMessageStatus.DELIVERED);

        // impl/langfuse — stamp the conversation coordinates on the turn trace
        // (main: LlmUsageContext.open → llm_usage_event.chat_session_id/turn_index).
        observability.current()
                .session(String.valueOf(session.getSessionToken()))
                .tenant(tenantId)
                .traceMetadata("session_kind", session.getSessionKind())
                .traceMetadata("turn_index",
                        messageRepository.countBySessionIdAndRole(session.getId(), ChatMessageRole.USER));

        // 5. Build conversation history
        List<LlmChatMessage> history = buildHistory(session);

        // 6. Build system prompt with job context
        // PM Gap B — pass requesting user's locale into the prompt so the
        // persona greets / scores in their language. Resolution chain:
        //   profile.locale -> Accept-Language -> company.locale -> 'en'
        // (Agent A: anonymous pt-BR visitors used to fall through to
        // company.locale and get English LLM output despite a Portuguese UI.)
        String locale = localeResolver.resolve(tenantId, userId, acceptLanguage);
        String systemPrompt = buildJobFitSystemPrompt(job, locale, immediateScore);

        // 7. Call LLM — BYOK-aware when userId is present.
        //    Wave 39 — pass requestKind so llm_usage_event rows are tagged
        //    with JOB_FIT_CHAT instead of UNSPECIFIED.
        //
        //    Spec 038 / ADR-008 — GRACEFUL_FALLBACK: catch LlmUnavailableException
        //    and return a degraded JobFitChatResponse so visitors / authenticated
        //    candidates never see a 5xx mid-conversation. Brand-protection rule.
        LlmCompletionResult result;
        try {
            result = (userId != null)
                ? byokAwareRouter.completeForUser(userId, tenantId, "JOB_FIT_CHAT", null, null, systemPrompt, history)
                : llmRouter.completeWithRequestAudited(tenantId, null, "JOB_FIT_CHAT", null, null, systemPrompt, history);
        } catch (LlmUnavailableException ex) {
            log.warn("job_fit_chat fallback jobSlug={} tenantId={} userId={} reason={}",
                jobSlug, tenantId, userId, ex.getMessage());
            // Save degraded assistant turn so the chat history reflects what
            // the visitor actually saw, marked FAILED so it doesn't pollute
            // future LLM context windows.
            String degradedMsg = "I'm temporarily unable to evaluate fit — please try again in a moment.";
            saveMessage(session, ChatMessageRole.ASSISTANT, degradedMsg, ChatMessageStatus.FAILED);
            session.setLastMessageAt(Instant.now());
            session.setMessageCount(session.getMessageCount() + 1);
            sessionRepository.save(session);
            return JobFitChatResponse.degraded(session.getSessionToken(), degradedMsg);
        }
        LlmResponse llmResponse = result.response();
        LlmSource source = result.source();

        // 8. Parse fit score from response
        String rawContent = llmResponse.content();
        JobFitChatResponse.FitScore fitScore = parseFitScore(rawContent);

        // 9. Clean response (remove score tags)
        String cleanMessage = cleanResponse(rawContent);

        // 10. Save assistant message
        ChatMessage assistantMsg = saveMessage(session, ChatMessageRole.ASSISTANT,
            cleanMessage, ChatMessageStatus.DELIVERED);
        assistantMsg.setTokensUsed(llmResponse.tokensUsed());
        assistantMsg.setLlmProvider(llmResponse.provider());
        assistantMsg.setLlmModel(llmResponse.model());
        assistantMsg.setLatencyMs((int) llmResponse.latencyMs());
        assistantMsg.setLlmSource(source == null ? LlmSource.PLATFORM_PROXY.name() : source.name());
        messageRepository.save(assistantMsg);

        // 11. Update session
        session.setLastMessageAt(Instant.now());
        session.setMessageCount(session.getMessageCount() + 2);
        // PM #7 Layer 3 — accumulate token usage for the session cap.
        tokenCapService.recordAfter(session, llmResponse.tokensUsed());
        sessionRepository.save(session);

        log.info("JobFit chat jobSlug={} tenantId={} userId={} fitScore={} tokens={} source={}",
            jobSlug, tenantId, userId,
            fitScore != null ? fitScore.overallScore() : "N/A",
            llmResponse.tokensUsed(), source);

        return new JobFitChatResponse(cleanMessage, session.getSessionToken(), fitScore);
    }

    @Transactional(readOnly = true)
    public JobPosting getActiveJobBySlug(String slug) {
        return jobPostingRepository.findBySlugAndStatusAndDeletedAtIsNull(slug, JobPostingStatus.ACTIVE)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + slug));
    }

    /** Backwards-compat overload — defaults to conversational scoring. */
    String buildJobFitSystemPrompt(JobPosting job, String locale) {
        return buildJobFitSystemPrompt(job, locale, false);
    }

    String buildJobFitSystemPrompt(JobPosting job, String locale, boolean immediateScore) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a friendly AI career assistant helping a candidate evaluate their fit for a job position.\n\n");
        sb.append("JOB DETAILS:\n");
        sb.append("- Title: ").append(job.getTitle()).append("\n");
        sb.append("- Description: ").append(job.getDescription()).append("\n");
        if (job.getRequirements() != null) {
            sb.append("- Requirements: ").append(job.getRequirements()).append("\n");
        }
        if (job.getBenefits() != null) {
            sb.append("- Benefits: ").append(job.getBenefits()).append("\n");
        }
        if (job.getLocation() != null) {
            sb.append("- Location: ").append(job.getLocation()).append("\n");
        }
        if (job.getWorkModel() != null) {
            sb.append("- Work model: ").append(job.getWorkModel()).append("\n");
        }
        if (job.getSalaryRange() != null) {
            sb.append("- Salary range: ").append(job.getSalaryRange()).append("\n");
        }
        if (job.getExperienceLevel() != null) {
            sb.append("- Experience level: ").append(job.getExperienceLevel()).append("\n");
        }
        if (job.getRequiredSkills() != null && !job.getRequiredSkills().isEmpty()) {
            sb.append("- Required skills: ").append(String.join(", ", job.getRequiredSkills())).append("\n");
        }
        if (job.getNiceToHaveSkills() != null && !job.getNiceToHaveSkills().isEmpty()) {
            sb.append("- Nice to have: ").append(String.join(", ", job.getNiceToHaveSkills())).append("\n");
        }

        // PM Gap B / Agent A — locale instruction. Default 'en' when blank/null.
        String safeLocale = (locale == null || locale.isBlank())
            ? LocaleResolverService.DEFAULT_LOCALE : locale;
        String languageName = LocaleResolverService.humanLanguageName(safeLocale);
        sb.append("\nINSTRUCTIONS:\n");
        sb.append("- Help the candidate understand if this role is a good fit for them.\n");
        if (immediateScore) {
            // One-shot fit-from-profile mode (JobFitFromProfileService): the user
            // message already contains every signal we have (skills + experience +
            // summary), so there's no need to ask follow-ups before scoring.
            sb.append("- The candidate has provided a full profile in their message — score it on this very response.\n");
        } else {
            sb.append("- Ask about their skills and experience conversationally.\n");
            sb.append("- After gathering enough info (usually 2-3 exchanges), calculate a fit score.\n");
        }
        sb.append("- Explain gaps honestly but constructively — suggest how they could upskill.\n");
        sb.append("- If the fit is good, encourage them to apply.\n");
        sb.append("- IMPORTANT: All human-readable text — your chat replies AND the [RECOMMENDATION:...] payload — must be written in ")
            .append(languageName)
            .append(". JSON keys, structural markers ([FIT_SCORE:], [MATCHED:], [GAPS:], [RECOMMENDATION:]) and skill names stay in English. If the candidate writes in another language, switch to match them.\n");
        sb.append("- Be concise and conversational.\n\n");

        if (immediateScore) {
            sb.append("SCORING (REQUIRED on this response — the candidate's full profile is already provided):\n");
        } else {
            sb.append("SCORING (include ONLY when you have enough info to score, after at least 2 exchanges):\n");
        }
        sb.append("When scoring, append these tags at the END of your message (they will be hidden from the user):\n");
        sb.append("[FIT_SCORE:XX] — overall fit 0-100\n");
        sb.append("[MATCHED:skill1,skill2,...] — skills the candidate has that match the job\n");
        sb.append("[GAPS:skill1,skill2,...] — required skills the candidate is missing\n");
        sb.append("[RECOMMENDATION:short recommendation text in ").append(languageName).append("]\n");
        if (!immediateScore) {
            sb.append("Do NOT include these tags in your first response.\n");
        }

        return sb.toString();
    }

    private ChatSession getOrCreateSession(Long tenantId, Long jobId, UUID sessionToken) {
        if (sessionToken != null) {
            Optional<ChatSession> existing = sessionRepository.findBySessionTokenAndStatus(
                sessionToken, ChatSessionStatus.ACTIVE);
            if (existing.isPresent()) {
                ChatSession session = existing.get();
                if (session.getLastMessageAt() != null &&
                    session.getLastMessageAt().isBefore(
                        Instant.now().minus(aiProperties.getChat().getSessionExpiryHours(), ChronoUnit.HOURS))) {
                    session.setStatus(ChatSessionStatus.EXPIRED);
                    sessionRepository.save(session);
                } else {
                    return session;
                }
            }
        }

        ChatSession session = new ChatSession();
        session.setTenantId(tenantId);
        // Migration 20260507050103 — typed anchor. JOB flow uses jobId,
        // profileId MUST be null per ck_chat_session_kind_columns.
        session.setJobId(jobId);
        session.setSessionKind(ChatSessionKind.JOB.name());
        session.setSessionToken(UUID.randomUUID());
        session.setStatus(ChatSessionStatus.ACTIVE);
        return sessionRepository.save(session);
    }

    private void enforceRateLimit(ChatSession session) {
        Instant oneMinuteAgo = Instant.now().minus(1, ChronoUnit.MINUTES);
        long recentCount = messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(
            session.getId(), ChatMessageRole.USER, oneMinuteAgo);
        if (recentCount >= aiProperties.getChat().getRateLimitPerMinute()) {
            throw new com.interviewme.aichat.exception.ChatRateLimitException(
                "Rate limit exceeded. Max " + aiProperties.getChat().getRateLimitPerMinute() + " messages per minute.");
        }
    }

    private ChatMessage saveMessage(ChatSession session, ChatMessageRole role,
                                     String content, ChatMessageStatus status) {
        ChatMessage msg = new ChatMessage();
        msg.setTenantId(session.getTenantId());
        msg.setSessionId(session.getId());
        msg.setRole(role);
        msg.setContent(content);
        msg.setStatus(status);
        return messageRepository.save(msg);
    }

    private List<LlmChatMessage> buildHistory(ChatSession session) {
        List<ChatMessage> recent = messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(session.getId());
        List<LlmChatMessage> history = new ArrayList<>();
        for (int i = recent.size() - 1; i >= 0; i--) {
            ChatMessage msg = recent.get(i);
            if (msg.getStatus() == ChatMessageStatus.FAILED) continue;
            String role = msg.getRole() == ChatMessageRole.USER ? "user" : "assistant";
            history.add(new LlmChatMessage(role, msg.getContent()));
        }
        return history;
    }

    static JobFitChatResponse.FitScore parseFitScore(String response) {
        if (response == null) return null;

        Matcher scoreMatcher = FIT_SCORE_PATTERN.matcher(response);
        if (!scoreMatcher.find()) return null;

        int score = Integer.parseInt(scoreMatcher.group(1));
        score = Math.min(100, Math.max(0, score));

        List<String> matched = parseSkillList(MATCHED_SKILLS_PATTERN, response);
        List<String> gaps = parseSkillList(GAP_SKILLS_PATTERN, response);

        String recommendation = "";
        Matcher recMatcher = RECOMMENDATION_PATTERN.matcher(response);
        if (recMatcher.find()) {
            recommendation = recMatcher.group(1).trim();
        }

        return new JobFitChatResponse.FitScore(score, matched, gaps, recommendation);
    }

    private static List<String> parseSkillList(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) return List.of();
        String raw = m.group(1).trim();
        if (raw.isEmpty()) return List.of();
        return Arrays.stream(raw.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    }

    static String cleanResponse(String response) {
        if (response == null) return null;
        return response
            .replaceAll("\\[FIT_SCORE:\\d+]", "")
            .replaceAll("\\[MATCHED:[^]]*]", "")
            .replaceAll("\\[GAPS:[^]]*]", "")
            .replaceAll("\\[RECOMMENDATION:[^]]*]", "")
            .trim();
    }
}
