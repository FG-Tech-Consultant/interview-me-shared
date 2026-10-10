package com.interviewme.byok.service;

import com.interviewme.aichat.byok.ByokConnectionProbe;
import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.exception.ByokBudgetExceededException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.aichat.lc4j.byok.ByokChatModelFactory;
import com.interviewme.lc4j.structured.FacadeChatModel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Bridges backend-side BYOK config lookup with the ai-chat module's
 * {@link LlmRouterService}. Callers in the backend (ChatService,
 * JobFitChatService, etc.) ask this service "complete this for user X",
 * and it routes through the user's BYOK config when present, falling
 * back to the platform default otherwise.
 *
 * <p>Lives in the backend module (not ai-chat) because BYOK persistence
 * is a backend concern. The ai-chat module remains BYOK-agnostic — it
 * just exposes {@link LlmRouterService#completeWithByokModel} (Spec 053 C-006: a neutral
 * {@link ByokModelSpec} instead of a hand-built client).
 *
 * <p>Wave 39 — enforces the per-user BYOK monthly token cap before
 * invoking the BYOK provider. Cap check uses {@link UsageQueryService}
 * which sums {@code llm_usage_event} rows scoped to (userId, BYOK_USER,
 * current month). Throws {@link ByokBudgetExceededException} (HTTP 429)
 * when the cap is exceeded.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ByokAwareLlmRouter {

    private final LlmRouterService llmRouter;
    private final UserLlmConfigService configService;
    private final UsageQueryService usageQueryService;

    /**
     * If the user has BYOK active, route through it (BYOK_USER source);
     * else fall back to platform default (PLATFORM_PROXY source).
     *
     * @param userId  authenticated user; if null, always uses platform default
     * @param tenantId resolved tenant of the calling user
     * @param providerOverride tenant-level platform provider override (used only on fallback)
     * @param modelOverride tenant-level platform model override (used only on fallback)
     */
    public LlmCompletionResult completeForUser(Long userId, Long tenantId,
                                                String providerOverride, String modelOverride,
                                                String systemPrompt, List<LlmChatMessage> history) {
        return completeForUser(userId, tenantId, null, providerOverride, modelOverride,
            systemPrompt, history);
    }

    /** Convenience: no per-tenant override, just user-aware routing. */
    public LlmCompletionResult completeForUser(Long userId, Long tenantId,
                                                String systemPrompt, List<LlmChatMessage> history) {
        return completeForUser(userId, tenantId, null, null, null, systemPrompt, history);
    }

    /**
     * Wave 39 — full-control variant exposing the audit {@code requestKind}.
     * All other overloads delegate here. Pass a stable kind like
     * {@code "JOB_FIT_CHAT"} or {@code "SALARY_SUGGESTION"} so admin rollups
     * are meaningful.
     */
    public LlmCompletionResult completeForUser(Long userId, Long tenantId, String requestKind,
                                                String providerOverride, String modelOverride,
                                                String systemPrompt, List<LlmChatMessage> history) {
        if (userId != null) {
            Optional<DecryptedByokConfig> byok = configService.resolveForCall(userId, tenantId);
            if (byok.isPresent()) {
                enforceByokBudget(userId);
                return completeWithByok(tenantId, userId, requestKind, specOf(byok.get()), systemPrompt, history);
            }
        }
        return llmRouter.completeWithRequestAudited(tenantId, userId, requestKind,
            providerOverride, modelOverride, systemPrompt, history);
    }

    /**
     * Spec 053 L-064 — branch-only accessor for LangChain4j callers (AiServices): the model to
     * use for this user's call. Resolved now, with {@link #completeForUser}'s rules:
     *
     * <ul>
     *   <li>user with an active BYOK config (tenant-checked by {@code resolveForCall}) → the
     *       monthly cap is enforced here ({@link ByokBudgetExceededException}), and the returned
     *       model calls {@code completeWithByokModel}, recording the test result (ok / mapped
     *       error code) on each call;</li>
     *   <li>otherwise (or {@code userId == null}) → the routed platform path
     *       ({@code completeWithRequestAudited}, no provider/model override).</li>
     * </ul>
     *
     * Both run through the facade, so gate, fake harness, audit and usage tracking are the same
     * as {@code completeForUser}; {@link FacadeChatModel#source()} tells which path was taken.
     */
    public FacadeChatModel chatModelForUser(Long tenantId, Long userId, String requestKind) {
        if (userId != null) {
            Optional<DecryptedByokConfig> byok = configService.resolveForCall(userId, tenantId);
            if (byok.isPresent()) {
                enforceByokBudget(userId);
                ByokModelSpec spec = specOf(byok.get());
                return new FacadeChatModel(LlmSource.BYOK_USER, (systemPrompt, history) ->
                    completeWithByok(tenantId, userId, requestKind, spec, systemPrompt, history));
            }
        }
        return new FacadeChatModel(LlmSource.PLATFORM_PROXY, (systemPrompt, history) ->
            llmRouter.completeWithRequestAudited(tenantId, userId, requestKind, null, null, systemPrompt, history));
    }

    public boolean userHasByok(Long userId, Long tenantId) {
        if (userId == null) return false;
        return configService.resolveForCall(userId, tenantId).isPresent();
    }

    private LlmCompletionResult completeWithByok(Long tenantId, Long userId, String requestKind, ByokModelSpec spec,
                                                 String systemPrompt, List<LlmChatMessage> history) {
        // Client construction failures (unknown provider, missing custom base URL) propagate
        // BEFORE the try, as they always did: they must not mark the stored config as FAILED.
        ByokChatModelFactory.create(spec, List.of());
        try {
            LlmCompletionResult result = llmRouter.completeWithByokModel(
                tenantId, userId, requestKind, spec, systemPrompt, history);
            configService.recordTestResult(userId, true, null);
            return result;
        } catch (RuntimeException e) {
            if (e instanceof ByokBudgetExceededException) {
                // Don't flag the BYOK config as failed — the provider was never contacted.
                throw e;
            }
            // Mark the BYOK config as failing so the UI shows the warning banner.
            String code = mapErrorCode(e);
            configService.recordTestResult(userId, false, code);
            throw e;
        }
    }

    private static ByokModelSpec specOf(DecryptedByokConfig cfg) {
        return ByokModelSpec.of(cfg.provider(), cfg.customBaseUrl(), cfg.model(), cfg.apiKey());
    }

    /**
     * Throws {@link ByokBudgetExceededException} when the user's MTD BYOK
     * usage is at or above the configured cap. Cheap query (single
     * indexed SUM, scoped to current month).
     */
    private void enforceByokBudget(Long userId) {
        long used = usageQueryService.getMonthlyTokensForUser(userId);
        long cap = usageQueryService.getMonthlyCap();
        if (used >= cap) {
            log.warn("byok_budget_exceeded userId={} used={} cap={}", userId, used, cap);
            throw new ByokBudgetExceededException(used, cap);
        }
    }

    /**
     * Maps a BYOK call failure to the UI error code by matching the exception's and its
     * direct cause's message text — exactly the pre-053 rule (a 400, for instance, stays
     * {@code PROVIDER_UNREACHABLE}). On this branch the cause is a LangChain4j exception, so it
     * is first translated back into the Spring web-client exception main's {@code RestClient}
     * threw for the same HTTP outcome ({@link ByokConnectionProbe#translate}), whose message
     * carries {@code "<status> <reason>: <body>"} as before.
     */
    static String mapErrorCode(Throwable e) {
        Throwable cause = e.getCause();
        if (cause instanceof RuntimeException rt) {
            cause = ByokConnectionProbe.translate(rt);
        }
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String causeMsg = cause == null || cause.getMessage() == null ? "" : cause.getMessage();
        String combined = (msg + " " + causeMsg).toLowerCase();
        if (combined.contains("401") || combined.contains("unauthorized") || combined.contains("forbidden")) {
            return "INVALID_API_KEY";
        }
        if (combined.contains("404") || combined.contains("not found")) {
            return "MODEL_NOT_FOUND";
        }
        if (combined.contains("429") || combined.contains("too many")) {
            return "RATE_LIMITED";
        }
        return "PROVIDER_UNREACHABLE";
    }
}
