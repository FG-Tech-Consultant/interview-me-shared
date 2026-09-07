package com.interviewme.salary.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.dto.SalarySuggestion.Source;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 31 — unit tests for {@link SalarySuggestionService}.
 *
 * <p>Covers spec 023 acceptance criteria for the suggest-salary
 * endpoint: AC-2 (happy path), AC-3 (cache hit), AC-7 (BYOK
 * isolation), AC-9 (cache key isolation), AC-(b1)/(b2)/(b3) (bounds
 * rejection paths), AC-(byok2) (BYOK failure fallback).
 */
class SalarySuggestionServiceTest {

    private LlmRouterService llmRouter;
    private ByokAwareLlmRouter byokAwareRouter;
    private Cache<String, SalarySuggestion> cache;
    private SalarySuggestionService service;

    private static final long TENANT = 100L;
    private static final long USER = 200L;

    @BeforeEach
    void setUp() {
        llmRouter = mock(LlmRouterService.class);
        byokAwareRouter = mock(ByokAwareLlmRouter.class);
        cache = Caffeine.newBuilder().maximumSize(100).recordStats().build();
        IsoCurrency iso = new IsoCurrency();
        SalaryBoundsValidator bounds = new SalaryBoundsValidator(Map.of(
            "BR", 200_000, "US", 80_000, "default", 50_000));
        service = new SalarySuggestionService(llmRouter, byokAwareRouter, cache, iso, bounds);

        when(byokAwareRouter.userHasByok(anyLong(), anyLong())).thenReturn(false);
    }

    private SalarySuggestRequest brSeniorBackendRemote() {
        return new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null);
    }

    private LlmCompletionResult llmReturning(String json) {
        LlmResponse resp = new LlmResponse(json, 100, "test-provider", "test-model", 5L);
        return new LlmCompletionResult(
            new LlmRequest("sys", List.of(), 800, 0.0, "test-model"),
            resp,
            LlmSource.PLATFORM_PROXY);
    }

    @Test
    void suggest_happyPath_returnsLlmAndCaches() {
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"market data\"}"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.LLM);
        assertThat(result.currency()).isEqualTo("BRL");
        assertThat(result.min()).isEqualTo(15000);
        assertThat(result.max()).isEqualTo(22000);
        assertThat(result.fromCache()).isFalse();
        assertThat(cache.estimatedSize()).isEqualTo(1);
    }

    @Test
    void suggest_secondCall_hitsCacheAndDoesNotCallLlm() {
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"x\"}"));

        service.suggest(TENANT, USER, brSeniorBackendRemote());
        SalarySuggestion second = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(second.fromCache()).isTrue();
        assertThat(second.source()).isEqualTo(Source.LLM);
        verify(llmRouter, times(1)).completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any());
    }

    @Test
    void suggest_outOfBounds_returnsFallbackAndDoesNotCache() {
        // max > 10*min trips the hallucination guard.
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":1,\"max\":9999999,\"reasoning\":\"hallucinated\"}"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        assertThat(result.min()).isNull();
        assertThat(result.max()).isNull();
        assertThat(cache.estimatedSize()).isZero();

        // Second call must hit LLM again (no cache poisoning).
        service.suggest(TENANT, USER, brSeniorBackendRemote());
        verify(llmRouter, times(2)).completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any());
    }

    @Test
    void suggest_invalidCurrency_returnsFallback() {
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"XYZ\",\"min\":10000,\"max\":20000,\"reasoning\":\"\"}"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
    }

    @Test
    void suggest_perCountryCeiling_brOverlimit_returnsFallback() {
        // BR ceiling = 200_000 BRL/month. 500_000 trips it.
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":50000,\"max\":500000,\"reasoning\":\"\"}"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
    }

    @Test
    void suggest_byokActive_bypassesCacheAndCallsByokRouter() {
        when(byokAwareRouter.userHasByok(USER, TENANT)).thenReturn(true);
        when(byokAwareRouter.completeForUser(eq(USER), eq(TENANT), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"byok\"}"));

        service.suggest(TENANT, USER, brSeniorBackendRemote());
        // Second call also bypasses cache — both invocations hit byok router.
        service.suggest(TENANT, USER, brSeniorBackendRemote());

        verify(byokAwareRouter, times(2))
            .completeForUser(eq(USER), eq(TENANT), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any());
        verify(llmRouter, never()).completeWithRequestAudited(anyLong(), any(), anyString(), any(), any(), anyString(), any());
        assertThat(cache.estimatedSize()).isZero();
    }

    @Test
    void suggest_byokFails_returnsFallback() {
        when(byokAwareRouter.userHasByok(USER, TENANT)).thenReturn(true);
        when(byokAwareRouter.completeForUser(eq(USER), eq(TENANT), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenThrow(new RuntimeException("Bad API key"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        assertThat(result.reasoning()).contains("BYOK");
    }

    @Test
    void cacheKeyIsolation_differentTuples_getDifferentEntries() {
        when(llmRouter.completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any()))
            .thenReturn(llmReturning(
                "{\"currency\":\"BRL\",\"min\":10000,\"max\":15000,\"reasoning\":\"\"}"));

        SalarySuggestRequest backend = new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null);
        SalarySuggestRequest frontend = new SalarySuggestRequest("Frontend", "Senior", "BR", null, "Remote", null);

        service.suggest(TENANT, USER, backend);
        service.suggest(TENANT, USER, frontend);

        verify(llmRouter, times(2)).completeWithRequestAudited(eq(TENANT), any(), eq("SALARY_SUGGESTION"), any(), any(), anyString(), any());
        assertThat(cache.estimatedSize()).isEqualTo(2);
    }

    @Test
    void suggest_invalidRequestCurrency_shortCircuitsBeforeLlm() {
        SalarySuggestRequest req = new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", "ZZZ");

        SalarySuggestion result = service.suggest(TENANT, USER, req);

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        verify(llmRouter, never()).completeWithRequestAudited(anyLong(), any(), anyString(), any(), any(), anyString(), any());
    }

    @Test
    void parseLlmJson_handlesMarkdownFences() {
        String wrapped = """
            ```json
            {"currency":"USD","min":5000,"max":8000,"reasoning":"sample"}
            ```
            """;
        SalarySuggestion parsed = service.parseLlmJson(wrapped);
        assertThat(parsed).isNotNull();
        assertThat(parsed.currency()).isEqualTo("USD");
        assertThat(parsed.min()).isEqualTo(5000);
    }
}
