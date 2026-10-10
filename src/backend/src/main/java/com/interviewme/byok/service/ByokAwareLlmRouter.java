package com.interviewme.byok.service;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.springai.byok.ByokChatModelFactory;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.exception.ByokBudgetExceededException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.aichat.springai.structured.StructuredCall;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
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
                return completeByok(tenantId, userId, requestKind, specOf(byok.get()), systemPrompt, history);
            }
        }
        return llmRouter.completeWithRequestAudited(tenantId, userId, requestKind,
            providerOverride, modelOverride, systemPrompt, history);
    }

    /**
     * Spec 053 S-064 — branch-only accessor for framework-native callers
     * ({@code ChatClient...call().entity(..)}). Same decision as {@link #completeForUser}:
     *
     * <ul>
     *   <li>user with an active BYOK config (tenant-checked by
     *       {@link UserLlmConfigService#resolveForCall}): the monthly token cap is enforced
     *       now ({@link ByokBudgetExceededException}), and the returned client calls the user's
     *       model through {@link LlmRouterService#completeWithByokModel} (same gate, fake-LLM
     *       harness, usage tracking as {@code BYOK_USER}, bounded model cache). Each call
     *       records the test result on the config, exactly as {@code completeForUser} does;</li>
     *   <li>otherwise (no user, no config): the platform routed client
     *       ({@link LlmRouterService#chatClient}), with failover and usage tracking.</li>
     * </ul>
     *
     * <p>{@code requestKind} attributes the BYOK call; platform calls take it from the advisor
     * params the caller sets.
     */
    public ChatClient chatClientForUser(Long tenantId, Long userId, String requestKind) {
        if (userId != null) {
            Optional<DecryptedByokConfig> byok = configService.resolveForCall(userId, tenantId);
            if (byok.isPresent()) {
                enforceByokBudget(userId);
                return ChatClient.create(new ByokCallChatModel(tenantId, userId, requestKind, specOf(byok.get())));
            }
        }
        return llmRouter.chatClient(null, null);
    }

    private static ByokModelSpec specOf(DecryptedByokConfig cfg) {
        return ByokModelSpec.of(cfg.provider(), cfg.customBaseUrl(), cfg.model(), cfg.apiKey());
    }

    private LlmCompletionResult completeByok(Long tenantId, Long userId, String requestKind, ByokModelSpec spec,
                                             String systemPrompt, List<LlmChatMessage> history) {
        // Model construction failures (unknown provider, missing custom base URL) propagate
        // BEFORE the try, as they always did: they must not mark the stored config as FAILED.
        ByokChatModelFactory.preflight(spec);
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

    /**
     * The {@link ChatModel} behind a BYOK {@link ChatClient}: maps the prompt back to the
     * audit types and runs it through {@link #completeByok}. The facade already applies the
     * gate, the fake-LLM advisor and usage tracking, so the client built on this model has no
     * advisors of its own (no double tracking). The tracked response and its
     * {@code BYOK_USER} source ride on the response metadata
     * ({@link LlmAdvisorContext#LLM_RESPONSE}, {@link StructuredCall#META_SOURCE}).
     */
    private final class ByokCallChatModel implements ChatModel {

        private final Long tenantId;
        private final Long userId;
        private final String requestKind;
        private final ByokModelSpec spec;

        private ByokCallChatModel(Long tenantId, Long userId, String requestKind, ByokModelSpec spec) {
            this.tenantId = tenantId;
            this.userId = userId;
            this.requestKind = requestKind;
            this.spec = spec;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            LlmRequest request = LlmMessageMapper.toLlmRequest(prompt, 0, 0.0, requestKind, userId, tenantId);
            LlmCompletionResult result = completeByok(tenantId, userId, requestKind, spec,
                request.systemPrompt(), request.messages());
            return ChatResponse.builder()
                .generations(List.of(new Generation(new AssistantMessage(result.response().content()))))
                .metadata(LlmAdvisorContext.LLM_RESPONSE, result.response())
                .metadata(StructuredCall.META_SOURCE, result.source())
                .build();
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().build();
        }
    }

    public boolean userHasByok(Long userId, Long tenantId) {
        if (userId == null) return false;
        return configService.resolveForCall(userId, tenantId).isPresent();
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
     * direct cause's message text — exactly the pre-053 rule (Spec 053 C-006 keeps it; a
     * 400, for instance, stays {@code PROVIDER_UNREACHABLE}). Package-private static only
     * so the characterization test can pin it.
     */
    static String mapErrorCode(Throwable e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        Throwable cause = e.getCause();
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
