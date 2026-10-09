package com.interviewme.salary.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.lc4j.structured.SalaryAssistant;
import com.interviewme.lc4j.structured.StructuredCalls;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.dto.SalarySuggestion.Source;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import dev.langchain4j.model.chat.ChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wave 31 — LLM-backed salary suggestion service.
 *
 * <p>Flow: cache lookup (skipped under BYOK) → LLM call (BYOK-aware via
 * {@link ByokAwareLlmRouter}) → JSON parse → bounds validation
 * ({@link SalaryBoundsValidator}, {@link IsoCurrency}, {@code max>min},
 * {@code max<10*min}) → cache store (only on {@code source=LLM} AND
 * non-BYOK). On any failure, returns {@link Source#FALLBACK} so the UI
 * can fall back to manual entry — never throws past the controller.
 *
 * <p>See spec 023 §0 design notes for cache-key rationale (admin1Code
 * intentionally excluded — collapses cache hit rate otherwise).
 */
@Service
@Slf4j
public class SalarySuggestionService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String REQUEST_KIND = "SALARY_SUGGESTION";
    private static final Pattern JSON_BLOCK = Pattern.compile("\\{[^{}]*\\}", Pattern.DOTALL);

    private final LlmRouterService llmRouter;
    private final ByokAwareLlmRouter byokAwareRouter;
    private final Cache<String, SalarySuggestion> cache;
    private final IsoCurrency isoCurrency;
    private final SalaryBoundsValidator bounds;

    public SalarySuggestionService(
            LlmRouterService llmRouter,
            ByokAwareLlmRouter byokAwareRouter,
            Cache<String, SalarySuggestion> salarySuggestionCache,
            IsoCurrency isoCurrency,
            SalaryBoundsValidator bounds) {
        this.llmRouter = llmRouter;
        this.byokAwareRouter = byokAwareRouter;
        this.cache = salarySuggestionCache;
        this.isoCurrency = isoCurrency;
        this.bounds = bounds;
    }

    @Transactional(readOnly = true)
    public SalarySuggestion suggest(Long tenantId, Long userId, SalarySuggestRequest req) {
        // Reject blatantly bad currency at the door so we don't burn an LLM call.
        if (req.currency() != null && !isoCurrency.isValid(req.currency().toUpperCase(Locale.ROOT))) {
            log.info("salary_suggest invalid_request_currency tenant={} cur={}", tenantId, req.currency());
            return SalarySuggestion.fallback("Invalid currency code");
        }

        boolean byokActive = (userId != null) && byokAwareRouter.userHasByok(userId, tenantId);
        String key = cacheKey(req);

        if (!byokActive) {
            SalarySuggestion cached = cache.getIfPresent(key);
            if (cached != null) {
                log.debug("salary_suggest cache_hit key={}", key);
                return cached.withFromCache(true);
            }
        }

        SalarySuggestion result;
        try {
            SalarySuggestion parsed = callLlm(tenantId, userId, byokActive, req);
            if (parsed == null) {
                return SalarySuggestion.fallback("LLM response unparseable — manual entry required");
            }
            if (!validateBounds(parsed, req.countryIso2())) {
                log.info("salary_suggest bounds_fail tenant={} country={} min={} max={} cur={}",
                    tenantId, req.countryIso2(), parsed.min(), parsed.max(), parsed.currency());
                return SalarySuggestion.fallback("LLM response out of bounds — manual entry required");
            }
            result = parsed;
        } catch (RuntimeException e) {
            String reason = byokActive
                ? "BYOK call failed — manual entry required"
                : "LLM call failed — manual entry required";
            log.warn("salary_suggest llm_error tenant={} byok={} err={}", tenantId, byokActive, e.toString());
            return SalarySuggestion.fallback(reason);
        }

        // Cache only on platform path AND LLM source AND bounds-pass.
        if (!byokActive && result.source() == Source.LLM) {
            cache.put(key, result);
        }
        return result;
    }

    // ────────────────────────────────────────────────────────────────────────
    // Internal helpers
    // ────────────────────────────────────────────────────────────────────────

    String cacheKey(SalarySuggestRequest req) {
        return "salary:" + SalaryPrompts.PROMPT_VERSION + ":"
            + req.roleFamily().toLowerCase(Locale.ROOT).trim() + ":"
            + req.seniority().toLowerCase(Locale.ROOT).trim() + ":"
            + req.countryIso2().toUpperCase(Locale.ROOT).trim() + ":"
            + req.workModel().toLowerCase(Locale.ROOT).trim();
    }

    /**
     * Spec 053 L-062 — the call is a LangChain4j AiServices method returning
     * {@link SalaryAssistant.Estimate}. BYOK users get their model from
     * {@link ByokAwareLlmRouter#chatModelForUser} (cap, tenant check, test-result recording);
     * everyone else the routed platform model, attributed to SALARY_SUGGESTION. A reply
     * LangChain4j cannot map falls back to main's parser ({@link #parseLlmJson}).
     *
     * @return the parsed suggestion, or {@code null} when the reply is unparseable
     */
    private SalarySuggestion callLlm(Long tenantId, Long userId, boolean byokActive, SalarySuggestRequest req) {
        String userMsg = SalaryPrompts.userTemplate(req);
        // Wave 39 — tag with SALARY_SUGGESTION so admin token rollups can
        // see how much the salary suggester is consuming.
        ChatModel model = byokActive
            ? byokAwareRouter.chatModelForUser(tenantId, userId, REQUEST_KIND)
            : StructuredCalls.attributed(llmRouter.chatModel(null, null), tenantId, userId, REQUEST_KIND);
        SalaryAssistant assistant = StructuredCalls.assistant(SalaryAssistant.class, model);
        SalarySuggestion parsed = StructuredCalls.parseOrFallback(
            () -> fromEstimate(assistant.suggest(SalaryPrompts.SYSTEM_PROMPT, userMsg)),
            this::parseLlmJson);
        log.info("salary_suggest llm_call tenant={} byok={} parsed={}", tenantId, byokActive, parsed != null);
        return parsed;
    }

    /** Main's field rules over the framework-parsed record: no currency = unparseable, missing bound = -1. */
    public static SalarySuggestion fromEstimate(SalaryAssistant.Estimate e) {
        if (e == null || e.currency() == null) return null;
        return new SalarySuggestion(
            e.currency().toUpperCase(Locale.ROOT),
            e.min() != null ? e.min() : -1,
            e.max() != null ? e.max() : -1,
            Source.LLM,
            e.reasoning() != null ? e.reasoning() : "",
            Instant.now(),
            false);
    }

    /** Main's parser (fence strip, first flat {...}, readTree); the fallback of the LangChain4j path. */
    public SalarySuggestion parseLlmJson(String content) {
        if (content == null || content.isBlank()) return null;
        String json = content.trim();
        // Strip markdown fences if the model added them.
        if (json.startsWith("```")) {
            int firstNl = json.indexOf('\n');
            if (firstNl > 0) json = json.substring(firstNl + 1);
            if (json.endsWith("```")) json = json.substring(0, json.length() - 3);
            json = json.trim();
        }
        // If still not a clean JSON object, regex-extract the first {...} block.
        if (!json.startsWith("{")) {
            Matcher m = JSON_BLOCK.matcher(json);
            if (m.find()) json = m.group();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            String currency = node.path("currency").asText(null);
            if (currency == null) return null;
            int min = node.path("min").asInt(-1);
            int max = node.path("max").asInt(-1);
            String reasoning = node.path("reasoning").asText("");
            return new SalarySuggestion(
                currency.toUpperCase(Locale.ROOT),
                min, max,
                Source.LLM,
                reasoning,
                Instant.now(),
                false);
        } catch (Exception e) {
            log.debug("salary_suggest parse_error err={}", e.toString());
            return null;
        }
    }

    boolean validateBounds(SalarySuggestion s, String countryIso2) {
        if (s.min() == null || s.max() == null) return false;
        if (s.min() <= 0) return false;
        if (s.max() <= s.min()) return false;
        // Reject "junior gets $300k" hallucinations: max must not be >10× min.
        if ((long) s.max() > 10L * s.min()) return false;
        if (!isoCurrency.isValid(s.currency())) return false;
        return bounds.withinSanity(s.max(), countryIso2);
    }
}
