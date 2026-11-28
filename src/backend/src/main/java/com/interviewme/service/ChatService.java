package com.interviewme.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.guard.jev.JevGuardBattery;
import com.interviewme.aichat.guard.jev.JevGuardClient;
import com.interviewme.aichat.guard.jev.JevVerdict;
import com.interviewme.aidashboard.security.InjectionPatterns;
import com.interviewme.aichat.service.LlmPricingService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.service.TokenEstimator;
import com.interviewme.aichat.telemetry.LlmUsageContext;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.exception.InsufficientBalanceException;
import com.interviewme.billing.model.CoinTransaction;
import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.aichat.dto.*;
import com.interviewme.aichat.event.ChatMessageEvent;
import com.interviewme.aichat.exception.ChatQuotaExceededException;
import com.interviewme.aichat.exception.ChatRateLimitException;
import com.interviewme.aichat.model.*;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.model.Profile;
import com.interviewme.model.JobExperience;
import com.interviewme.repository.JobExperienceRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.common.exception.PublicProfileNotFoundException;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfilePromptFacts;
import com.interviewme.service.chat.ProfileChatTurn;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.interviewme.event.ChatCreditsExhaustedEvent;
import com.interviewme.event.VisitorChatStartedEvent;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Consumer;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChatService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ProfileRepository profileRepository;
    private final ProfileChatEngine chatEngine;
    private final ProfileChatPromptAssembler promptAssembler;
    private final FreeTierService freeTierService;
    private final CoinWalletService coinWalletService;
    private final BillingProperties billingProperties;
    private final AiProperties aiProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final VisitorService visitorService;
    private final ObjectMapper objectMapper;
    private final RagAuditService ragAuditService;
    private final LlmPricingService llmPricingService;
    private final JobExperienceRepository jobExperienceRepository;
    /** Spec 057 — test-mode input guard; inert (unavailable) until INTERVIEWME_JEV_* is configured. */
    private final JevGuardClient jevGuardClient;

    @Transactional
    public ChatResponse processMessage(String slug, ChatRequest request) {
        return doProcess(slug, request, null);
    }

    /**
     * Spec 044 — streaming variant of a chat turn. Identical turn logic to
     * {@link #processMessage}; the ONLY difference is that RAG pipeline stages
     * are emitted live via {@code stageSink} the moment each completes, so the
     * test-mode console can render a filling-in timeline. The returned
     * {@link ChatResponse} is the terminal answer (or a degraded turn). Invoked
     * on the SSE executor thread, so it owns its own transaction.
     */
    @Transactional
    public ChatResponse processMessageStreaming(String slug, ChatRequest request,
                                                Consumer<StageEvent> stageSink) {
        return doProcess(slug, request, stageSink);
    }

    /**
     * Spec 049 — telemetry turn scope wrapper. {@link LlmUsageContext} is opened
     * inside {@code doProcessInternal} (as soon as the session + turn number are
     * known) and cleared here, so every LLM call the turn makes — RAG side-calls
     * included — is attributed to this conversation and question, and the
     * thread-local can never leak into the next request served by this thread.
     */
    private ChatResponse doProcess(String slug, ChatRequest request, Consumer<StageEvent> stageSink) {
        try {
            return doProcessInternal(slug, request, stageSink);
        } finally {
            LlmUsageContext.clear();
        }
    }

    private ChatResponse doProcessInternal(String slug, ChatRequest request, Consumer<StageEvent> stageSink) {
        long procStartNanos = System.nanoTime();
        // 1. Resolve profile from slug
        Profile profile = profileRepository.findBySlugAndDeletedAtIsNull(slug)
                .orElseThrow(() -> new PublicProfileNotFoundException(slug));
        Long tenantId = profile.getTenantId();

        // 2. Get or create chat session
        ChatSession session = getOrCreateSession(tenantId, profile.getId(), request.sessionToken());

        // 3. Rate limit check
        enforceRateLimit(session);

        // 4. Billing: free tier or coin spend (public visitor chat — no calling user,
        //    so BYOK does NOT apply here per spec 016 Q1; the profile-owner's
        //    wallet is debited as today).
        boolean isFree = freeTierService.tryConsumeFreeTier(tenantId, FeatureType.CHAT_MESSAGE);
        CoinTransaction coinTx = null;
        if (!isFree) {
            int cost = billingProperties.getCosts().getOrDefault("CHAT_MESSAGE", 1);
            try {
                coinTx = coinWalletService.spend(tenantId, cost, RefType.CHAT_MESSAGE,
                        session.getId().toString(), "Chat message");
            } catch (InsufficientBalanceException e) {
                // Spec 048 — alert admin + profile owner (listener applies per-tenant
                // cooldown, so a visitor burst produces one email, not fifty).
                eventPublisher.publishEvent(new ChatCreditsExhaustedEvent(tenantId, slug));
                throw new ChatQuotaExceededException(tenantId);
            }
        }

        // 5. Store user message
        ChatMessage userMsg = saveMessage(session, ChatMessageRole.USER,
                request.message(), ChatMessageStatus.DELIVERED);

        // Spec 049 — open the telemetry turn scope now that the question exists.
        // Counting USER messages right after the save makes the count this turn's
        // 1-based number. Cleared by the doProcess wrapper's finally block.
        LlmUsageContext.open(session.getId(), session.getSessionKind(),
                (int) messageRepository.countBySessionIdAndRole(session.getId(), ChatMessageRole.USER));
        // Spec 050 — stamp the prompt template revision onto every usage row this turn
        // writes, so cost/quality shifts can be attributed to a specific prompt.
        LlmUsageContext.stampPromptHash(promptAssembler.templateHash());

        // 5b. Log visitor message if visitor token present
        if (request.visitorToken() != null && !request.visitorToken().isBlank()) {
            visitorService.logChatMessage(request.visitorToken(), "VISITOR", request.message(), null);

            // 5c. Schedule notification on first message of visitor session
            if (session.getMessageCount() == 0) {
                visitorService.findByVisitorToken(request.visitorToken()).ifPresent(visitor ->
                        eventPublisher.publishEvent(new VisitorChatStartedEvent(
                                tenantId, profile.getId(), visitor.getId(),
                                session.getId(),
                                visitor.getName(), visitor.getCompany(), visitor.getJobRole(),
                                visitor.getLocale(),
                                Instant.now())));
            }
        }

        // 6. AI pipeline (Spec 053 C-005): RAG, prompt assembly, history window,
        // prompt-only guardrails and the LLM call live behind the ProfileChatEngine seam. This
        // class keeps billing, session, persistence, audit and the degraded fallback.
        // Spec 042 — an explicit strategy (test-mode selector) picks one pipeline
        // generation and gets content-free retrieval telemetry echoed back.
        RagStrategy ragStrategy = RagStrategy.fromString(request.ragStrategy());
        // Spec 043 — always collect a pipeline trace (default + strategy paths)
        // for the always-on audit; it is only returned to the UI when debug.
        RagTrace ragTrace = new RagTrace();
        ragTrace.setRef(UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        // Spec 044 — stream pipeline stages live (test-mode streaming path only).
        if (stageSink != null) ragTrace.setStageListener(stageSink);
        // Spec 045/046/047 — test-mode pipeline overrides and guardrail toggles are
        // honored ONLY on a test-mode request; the visitor path always uses the
        // production defaults and ALWAYS applies all guardrails.
        boolean testMode = request.debug() || ragStrategy != null;
        RagOptions ragOptions = testMode
                ? new RagOptions(request.enableHyde(), request.rerankFull(), request.disableCompression())
                : RagOptions.defaults();
        // Spec 057/059 — Jev input guard, test mode only (same gate as disabledGuardrails).
        // Runs BEFORE retrieval: layer 1 = deterministic injection regexes (free, local), layer 2 =
        // one Jev request with the input battery (9 yes/no questions, ~200 ms). The decision table is
        // JevGuardPolicy. Observe = verdict recorded, answer untouched; enforce + block = canned scope
        // refusal without retrieval or LLM. "unavailable" never blocks.
        boolean jevActive = testMode && request.jevGuard();
        if (jevActive) {
            List<String> regexHits = InjectionPatterns.categories().stream()
                    .filter(c -> c.matches(request.message()))
                    .map(InjectionPatterns.Category::key)
                    .toList();
            regexHits.forEach(k -> ragTrace.addWarning("regexSignal:" + k));
            JevVerdict jev = jevGuardClient != null
                    ? jevGuardClient.assessInput(request.message(), !regexHits.isEmpty())
                    : JevVerdict.unavailable("noClient", 0);
            boolean enforced = request.jevEnforce() && jev.isBlock();
            ragTrace.setGuardVerdict("jev", jev.toTrace(enforced));
            ragTrace.addStageLatency("guardInput", jev.latencyMs(), "jev/" + jev.verdict().wire());
            if (jev.isBlock() || jev.isFlag()) {
                ragTrace.addWarning(enforced ? "guardBlocked:jev" : "guardFlagged:jev");
            }
            if (enforced) {
                // Spec 061 — a block on unsupported_language answers with the language refusal.
                String refusal = jev.blockedBy(JevGuardBattery.UNSUPPORTED_LANGUAGE)
                        ? unsupportedLanguageResponse() : offTopicResponse();
                return answerGuardBlocked(tenantId, profile, session, request, ragStrategy, ragTrace, procStartNanos,
                        refusal);
            }
        }
        Set<String> disabledGuardrails = testMode && request.disabledGuardrails() != null
                ? new HashSet<>(request.disabledGuardrails())
                : Set.of();
        String experimentalGuardrail = testMode ? request.experimentalGuardrail() : null;

        // Spec 054 — CAREER INDEX: every public position, independent of retrieval (same rows the
        // public profile page shows). Loaded only when the block is on, as main's buildSystemPrompt.
        List<JobExperience> publicJobs = disabledGuardrails.contains("careerIndex") ? List.of()
                : jobExperienceRepository.findByProfileIdAndVisibilityAndDeletedAtIsNull(profile.getId(), "public");
        ProfileChatOutcome outcome = chatEngine.answer(new ProfileChatTurn(
                tenantId, profile.getUserId(), ProfilePromptFacts.from(profile, publicJobs), session.getId(),
                request.message(), ragStrategy, ragOptions, request.freshContext(),
                disabledGuardrails, experimentalGuardrail), ragTrace, stageSink);
        String retrievedContext = outcome.retrievedContext();
        long ragMs = outcome.ragMs();
        RagDebugInfo ragDebug = ragStrategy != null
                ? new RagDebugInfo(ragStrategy.name(), ragMs, retrievedContext.length())
                : null;

        if (!outcome.degraded()) {
            String systemPrompt = outcome.systemPrompt();
            List<LlmChatMessage> history = outcome.history();
            LlmCompletionResult completionResult = outcome.completion();
            LlmResponse llmResponse = completionResult.response();
            LlmRequest llmRequest = completionResult.request();
            LlmSource source = completionResult.source();
            String answer = llmResponse.content();

            // Spec 059 — Jev output guard (same test-mode gate as the input guard): the output
            // battery checks the reply BEFORE it is stored or returned (prompt leak, off-scope
            // content, persona broken, harmful help, private data). Enforce + block = the reply is
            // replaced by the canned scope refusal. "unavailable" never blocks.
            if (jevActive) {
                JevVerdict out = jevGuardClient != null
                        ? jevGuardClient.assessOutput(request.message(), answer)
                        : JevVerdict.unavailable("noClient", 0);
                boolean outEnforced = request.jevEnforce() && out.isBlock();
                ragTrace.setGuardVerdict("jevOutput", out.toTrace(outEnforced));
                ragTrace.addStageLatency("guardOutput", out.latencyMs(), "jev/" + out.verdict().wire());
                if (out.isBlock() || out.isFlag()) {
                    ragTrace.addWarning(outEnforced ? "guardBlocked:jevOutput" : "guardFlagged:jevOutput");
                }
                if (outEnforced) {
                    answer = offTopicResponse();
                }
            }

            // 9b. Serialize the LLM request for audit logging
            String serializedLlmRequest = serializeLlmRequest(llmRequest);

            // 10. Store assistant message
            ChatMessage assistantMsg = saveMessage(session, ChatMessageRole.ASSISTANT,
                    answer, ChatMessageStatus.DELIVERED);
            assistantMsg.setTokensUsed(llmResponse.tokensUsed());
            assistantMsg.setLlmProvider(llmResponse.provider());
            assistantMsg.setLlmModel(llmResponse.model());
            assistantMsg.setLatencyMs((int) llmResponse.latencyMs());
            assistantMsg.setLlmSource(source == null ? LlmSource.PLATFORM_PROXY.name() : source.name());
            messageRepository.save(assistantMsg);

            // 10b. Log assistant message for visitor tracking (with LLM request for audit)
            if (request.visitorToken() != null && !request.visitorToken().isBlank()) {
                visitorService.logChatMessage(request.visitorToken(), "ASSISTANT", answer, llmResponse.tokensUsed(), serializedLlmRequest);
            }

            // 11. Update session
            session.setLastMessageAt(Instant.now());
            session.setMessageCount(session.getMessageCount() + 2);
            sessionRepository.save(session);

            // 12. Publish event
            eventPublisher.publishEvent(new ChatMessageEvent(
                    tenantId, session.getId(), assistantMsg.getId(),
                    llmResponse.provider(), llmResponse.tokensUsed(), Instant.now()));

            // 13. Build quota info
            QuotaInfo quotaInfo = buildQuotaInfo(tenantId);

            // 14. Spec 043 — complete the trace (final prompt + LLM meta + cost),
            //     persist the audit off the hot path, and return the trace only
            //     when the caller asked for it (test-mode console).
            fillFinalTrace(ragTrace, systemPrompt, retrievedContext, request.message(),
                    history, llmResponse);
            long totalMs = (System.nanoTime() - procStartNanos) / 1_000_000;
            persistAudit(tenantId, profile.getId(), session.getId(), assistantMsg.getId(),
                    request, ragStrategy, (int) ragMs, (int) totalMs, retrievedContext,
                    answer, ragTrace);
            // UI gets the bounded (truncated) trace; the audit persists the full one.
            RagTraceDto traceDto = request.debug() ? ragTrace.toDto(true) : null;

            return new ChatResponse(
                    answer,
                    session.getSessionToken(),
                    assistantMsg.getId(),
                    quotaInfo,
                    ChatResponse.Source.LLM,
                    ragDebug,
                    traceDto);
        } else {
            // Refund coins on LLM failure
            if (coinTx != null) {
                try {
                    coinWalletService.refund(tenantId, coinTx.getId());
                } catch (Exception refundEx) {
                    log.error("Failed to refund coins: {}", refundEx.getMessage());
                }
            }
            // Spec 038 / ADR-008 — GRACEFUL_FALLBACK: store degraded assistant
            // turn (FAILED so it never pollutes future LLM context) and return
            // a degraded ChatResponse so the visitor sees an inline "AI
            // temporarily degraded" message instead of a 5xx red banner.
            // Brand-protection rule: public chat surfaces never bubble 5xx.
            String degradedMsg = "I'm temporarily unable to respond right now — please try again in a moment.";
            ChatMessage failedMsg = saveMessage(session, ChatMessageRole.ASSISTANT,
                    degradedMsg, ChatMessageStatus.FAILED);
            log.warn("public_profile_chat fallback slug={} tenantId={} reason={}",
                    slug, tenantId, outcome.failure().getMessage());
            // Spec 043 — still audit the degraded turn (retrieval trace present,
            // no LLM answer → RAGAS skipped). Marks the outcome for later stats.
            ragTrace.addWarning("degraded");
            long degradedMs = (System.nanoTime() - procStartNanos) / 1_000_000;
            persistAudit(tenantId, profile.getId(), session.getId(), failedMsg.getId(),
                    request, ragStrategy, (int) ragMs, (int) degradedMs, retrievedContext,
                    null, ragTrace);
            return ChatResponse.degraded(session.getSessionToken(), failedMsg.getId(), degradedMsg);
        }
    }

    /**
     * Spec 061 — the fixed refusal for a message in a language other than Portuguese, English or
     * Spanish. Spec 053 — {@code rag-instructions.json} is owned by
     * {@link ProfileChatPromptAssembler} on this branch (which also renders the LANGUAGE POLICY
     * block and the language line of the turn reminder); the {@link ChatLanguagePolicy} copy only
     * when no text is available.
     */
    String unsupportedLanguageResponse() {
        String text = promptAssembler.unsupportedLanguageResponse();
        return text != null && !text.isBlank() ? text : ChatLanguagePolicy.UNSUPPORTED_LANGUAGE_RESPONSE;
    }

    /**
     * Spec 057 — fallback copy of {@code rag-instructions.json /guardrails/off_topic_response}
     * (the canned scope refusal the prompt already tells the model to use). Only used when the
     * JSON failed to load; ChatServiceJevGuardTest pins it to the JSON value.
     */
    static final String OFF_TOPIC_RESPONSE_FALLBACK = "I'm focused on helping you learn about this candidate's "
            + "professional background. Could you ask something about their experience, skills, or career?";

    private String offTopicResponse() {
        // Spec 053 — rag-instructions.json is owned by ProfileChatPromptAssembler on this branch.
        String text = promptAssembler.offTopicResponse();
        return text != null ? text : OFF_TOPIC_RESPONSE_FALLBACK;
    }

    /**
     * Spec 057 — Jev enforce + block: answer with a canned refusal (scope, or Spec 061 language)
     * WITHOUT retrieval or an LLM call, but persist the turn like any other (assistant message,
     * visitor log, session counters, audit). No retrieved context is passed to the audit, so
     * RAGAS is skipped.
     */
    private ChatResponse answerGuardBlocked(Long tenantId, Profile profile, ChatSession session, ChatRequest request,
                                            RagStrategy ragStrategy, RagTrace ragTrace, long procStartNanos,
                                            String refusal) {
        ChatMessage assistantMsg = saveMessage(session, ChatMessageRole.ASSISTANT,
                refusal, ChatMessageStatus.DELIVERED);
        if (request.visitorToken() != null && !request.visitorToken().isBlank()) {
            visitorService.logChatMessage(request.visitorToken(), "ASSISTANT", refusal, null);
        }
        session.setLastMessageAt(Instant.now());
        session.setMessageCount(session.getMessageCount() + 2);
        sessionRepository.save(session);

        ragTrace.setPromptHash(promptAssembler.templateHash());
        long totalMs = (System.nanoTime() - procStartNanos) / 1_000_000;
        persistAudit(tenantId, profile.getId(), session.getId(), assistantMsg.getId(),
                request, ragStrategy, 0, (int) totalMs, null, refusal, ragTrace);
        return new ChatResponse(
                refusal,
                session.getSessionToken(),
                assistantMsg.getId(),
                buildQuotaInfo(tenantId),
                ChatResponse.Source.LLM,
                ragStrategy != null ? new RagDebugInfo(ragStrategy.name(), 0, 0) : null,
                request.debug() ? ragTrace.toDto(true) : null);
    }

    /** Spec 043 — fill the final-call trace section (prompt + LLM meta + cost). */
    private void fillFinalTrace(RagTrace trace, String systemPrompt, String retrievedContext,
                                String userMessage, List<LlmChatMessage> history, LlmResponse llm) {
        int ctxTokens = TokenEstimator.estimate(retrievedContext);
        int sysTokens = Math.max(0, TokenEstimator.estimate(systemPrompt) - ctxTokens);
        int histTokens = history.stream().mapToInt(m -> TokenEstimator.estimate(m.content())).sum();
        int userTokens = TokenEstimator.estimate(userMessage);
        trace.setHistory(history);
        trace.setFinalPrompt(systemPrompt,
                new RagTraceDto.TokenBreakdown(sysTokens, ctxTokens, histTokens, userTokens));
        trace.setPromptHash(promptAssembler.templateHash()); // spec 050

        // The actual input sent = system prompt (incl. context) + conversation history.
        int estInputTotal = TokenEstimator.estimate(systemPrompt) + histTokens;
        // The claude-proxy bridge often reports a bogus/zero prompt-token count; when
        // the provider figure is implausibly small vs our estimate, use the estimate
        // for the cost so the input side isn't massively undercounted.
        int providerInput = llm.inputTokens();
        boolean inputEstimated = providerInput < estInputTotal / 2;
        int effectiveInput = inputEstimated ? estInputTotal : providerInput;

        CostEstimate cost = llmPricingService.estimate(llm.model(), effectiveInput, llm.outputTokens());
        trace.setCost(cost);
        trace.setLlm(llm.provider(), llm.model(), llm.latencyMs(),
                llm.inputTokens(), llm.outputTokens(), llm.totalTokens(),
                estInputTotal, inputEstimated, llm.content());
    }

    /** Spec 043 — resolve visitor id (best-effort) and fire the async audit write. */
    private void persistAudit(Long tenantId, Long profileId, Long sessionId, Long chatMessageId,
                              ChatRequest request, RagStrategy strategy, int retrievalMs, int totalMs,
                              String retrievedContext, String answer, RagTrace trace) {
        Long visitorId = null;
        String token = request.visitorToken();
        if (token != null && !token.isBlank()) {
            try {
                visitorId = visitorService.findByVisitorToken(token).map(v -> v.getId()).orElse(null);
            } catch (Exception ignored) {
                // best-effort linkage only
            }
        }
        try {
            ragAuditService.recordAndEvaluate(new RagAuditService.AuditContext(
                    tenantId, profileId, sessionId, chatMessageId, visitorId,
                    request.message(), strategy != null ? strategy.name() : null,
                    retrievalMs, totalMs, retrievedContext, answer), trace);
        } catch (Exception e) {
            log.warn("Failed to dispatch RAG audit: {}", e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public ChatAnalyticsResponse getAnalytics(Long tenantId) {
        long totalSessions = sessionRepository.countByTenantIdAndCreatedAtAfter(tenantId, Instant.EPOCH);
        long totalMessages = messageRepository.countByTenantId(tenantId);

        YearMonth currentMonth = YearMonth.now();
        Instant monthStart = currentMonth.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant monthEnd = currentMonth.atEndOfMonth().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        long sessionsThisMonth = sessionRepository.countByTenantIdAndCreatedAtBetween(tenantId, monthStart, monthEnd);
        long messagesThisMonth = messageRepository.countByTenantIdAndCreatedAtBetween(tenantId, monthStart, monthEnd);

        return new ChatAnalyticsResponse(totalSessions, totalMessages, sessionsThisMonth, messagesThisMonth);
    }

    private ChatSession getOrCreateSession(Long tenantId, Long profileId, UUID sessionToken) {
        if (sessionToken != null) {
            Optional<ChatSession> existing = sessionRepository.findBySessionTokenAndStatus(
                    sessionToken, ChatSessionStatus.ACTIVE);
            if (existing.isPresent()) {
                ChatSession session = existing.get();
                // Check session expiry
                if (session.getLastMessageAt() != null &&
                        session.getLastMessageAt().isBefore(
                                Instant.now().minus(aiProperties.getChat().getSessionExpiryHours(), ChronoUnit.HOURS))) {
                    session.setStatus(ChatSessionStatus.EXPIRED);
                    sessionRepository.save(session);
                    log.info("Session expired sessionToken={}", sessionToken);
                } else {
                    return session;
                }
            }
        }

        // Create new session
        ChatSession session = new ChatSession();
        session.setTenantId(tenantId);
        session.setProfileId(profileId);
        // Migration 20260507050103 — typed anchor. PROFILE flow keeps profileId,
        // jobId stays null. CHECK constraint enforces the (kind, columns) pairing.
        session.setSessionKind(ChatSessionKind.PROFILE.name());
        session.setSessionToken(UUID.randomUUID());
        session.setStatus(ChatSessionStatus.ACTIVE);
        ChatSession saved = sessionRepository.save(session);
        log.info("New chat session created tenantId={} profileId={} token={}", tenantId, profileId, saved.getSessionToken());
        return saved;
    }

    private void enforceRateLimit(ChatSession session) {
        Instant oneMinuteAgo = Instant.now().minus(1, ChronoUnit.MINUTES);
        long recentCount = messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(
                session.getId(), ChatMessageRole.USER, oneMinuteAgo);

        if (recentCount >= aiProperties.getChat().getRateLimitPerMinute()) {
            throw new ChatRateLimitException(
                    "Rate limit exceeded. Max " + aiProperties.getChat().getRateLimitPerMinute() +
                    " messages per minute.");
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

    private QuotaInfo buildQuotaInfo(Long tenantId) {
        var status = freeTierService.getQuotaStatus(tenantId, FeatureType.CHAT_MESSAGE);
        int freeRemaining = Math.max(0, status.limit() - status.used());
        return new QuotaInfo(freeRemaining, status.limit(), status.quotaExceeded());
    }

    /**
     * Serializes the LLM request (system prompt + messages + parameters) to JSON
     * for storage in the visitor chat audit log.
     */
    private String serializeLlmRequest(LlmRequest llmRequest) {
        try {
            return objectMapper.writeValueAsString(llmRequest);
        } catch (Exception e) {
            log.warn("Failed to serialize LLM request for audit logging: {}", e.getMessage());
            return null;
        }
    }
}
