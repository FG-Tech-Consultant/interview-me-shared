package com.interviewme.salary.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.salary.dto.SalarySuggestRequest;
import com.interviewme.salary.dto.SalarySuggestion;
import com.interviewme.salary.dto.SalarySuggestion.Source;
import com.interviewme.salary.validation.IsoCurrency;
import com.interviewme.salary.validation.SalaryBoundsValidator;
import com.interviewme.springai.structured.SalaryChatCalls;
import com.interviewme.springai.structured.ScriptedChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 31 — unit tests for {@link SalarySuggestionService}.
 *
 * <p>Covers spec 023 acceptance criteria for the suggest-salary
 * endpoint: AC-2 (happy path), AC-3 (cache hit), AC-7 (BYOK
 * isolation), AC-9 (cache key isolation), AC-(b1)/(b2)/(b3) (bounds
 * rejection paths), AC-(byok2) (BYOK failure fallback).
 *
 * <p>Spec 053 S-065 — the LLM is a {@link ScriptedChatModel} behind a real {@code ChatClient}
 * (platform: {@code llmRouter.chatClient(null, null)}; BYOK:
 * {@code byokAwareRouter.chatClientForUser(..)}), fed the same synthetic raw replies as main's
 * router mocks. Assertions are unchanged; call counts come from the scripted model.
 */
class SalarySuggestionServiceTest {

    private LlmRouterService llmRouter;
    private ByokAwareLlmRouter byokAwareRouter;
    private Cache<String, SalarySuggestion> cache;
    private SalarySuggestionService service;
    private ScriptedChatModel platform;
    private ScriptedChatModel byok;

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
        service = new SalarySuggestionService(llmRouter, byokAwareRouter, cache, iso, bounds,
            new SalaryChatCalls(new AiProperties()));

        when(byokAwareRouter.userHasByok(anyLong(), anyLong())).thenReturn(false);
        when(llmRouter.chatClient(isNull(), isNull())).thenAnswer(inv -> platform.client());
        when(byokAwareRouter.chatClientForUser(eq(TENANT), eq(USER), eq("SALARY_SUGGESTION")))
            .thenAnswer(inv -> byok.client());
        platform = ScriptedChatModel.failing(new IllegalStateException("platform LLM not scripted"));
        byok = ScriptedChatModel.failing(new IllegalStateException("BYOK LLM not scripted"));
    }

    private SalarySuggestRequest brSeniorBackendRemote() {
        return new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null);
    }

    private void platformReturns(String json) {
        platform = ScriptedChatModel.replying(json);
    }

    /** Platform calls made with the SALARY_SUGGESTION kind for TENANT. */
    private long platformSalaryCalls() {
        return platform.calls().stream()
            .filter(c -> "SALARY_SUGGESTION".equals(c.requestKind()) && Long.valueOf(TENANT).equals(c.tenantId()))
            .count();
    }

    @Test
    void suggest_happyPath_returnsLlmAndCaches() {
        platformReturns("{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"market data\"}");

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
        platformReturns("{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"x\"}");

        service.suggest(TENANT, USER, brSeniorBackendRemote());
        SalarySuggestion second = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(second.fromCache()).isTrue();
        assertThat(second.source()).isEqualTo(Source.LLM);
        assertThat(platformSalaryCalls()).isEqualTo(1);
    }

    @Test
    void suggest_outOfBounds_returnsFallbackAndDoesNotCache() {
        // max > 10*min trips the hallucination guard.
        platformReturns("{\"currency\":\"BRL\",\"min\":1,\"max\":9999999,\"reasoning\":\"hallucinated\"}");

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        assertThat(result.min()).isNull();
        assertThat(result.max()).isNull();
        assertThat(cache.estimatedSize()).isZero();

        // Second call must hit LLM again (no cache poisoning).
        service.suggest(TENANT, USER, brSeniorBackendRemote());
        assertThat(platformSalaryCalls()).isEqualTo(2);
    }

    @Test
    void suggest_invalidCurrency_returnsFallback() {
        platformReturns("{\"currency\":\"XYZ\",\"min\":10000,\"max\":20000,\"reasoning\":\"\"}");

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
    }

    @Test
    void suggest_perCountryCeiling_brOverlimit_returnsFallback() {
        // BR ceiling = 200_000 BRL/month. 500_000 trips it.
        platformReturns("{\"currency\":\"BRL\",\"min\":50000,\"max\":500000,\"reasoning\":\"\"}");

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
    }

    @Test
    void suggest_byokActive_bypassesCacheAndCallsByokRouter() {
        when(byokAwareRouter.userHasByok(USER, TENANT)).thenReturn(true);
        byok = ScriptedChatModel.replying(
                "{\"currency\":\"BRL\",\"min\":15000,\"max\":22000,\"reasoning\":\"byok\"}");

        service.suggest(TENANT, USER, brSeniorBackendRemote());
        // Second call also bypasses cache — both invocations hit byok router.
        service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(byok.calls()).hasSize(2)
            .allSatisfy(c -> assertThat(c.requestKind()).isEqualTo("SALARY_SUGGESTION"));
        verify(llmRouter, never()).chatClient(isNull(), isNull());
        assertThat(cache.estimatedSize()).isZero();
    }

    @Test
    void suggest_byokFails_returnsFallback() {
        when(byokAwareRouter.userHasByok(USER, TENANT)).thenReturn(true);
        byok = ScriptedChatModel.failing(new RuntimeException("Bad API key"));

        SalarySuggestion result = service.suggest(TENANT, USER, brSeniorBackendRemote());

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        assertThat(result.reasoning()).contains("BYOK");
    }

    @Test
    void cacheKeyIsolation_differentTuples_getDifferentEntries() {
        platformReturns("{\"currency\":\"BRL\",\"min\":10000,\"max\":15000,\"reasoning\":\"\"}");

        SalarySuggestRequest backend = new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", null);
        SalarySuggestRequest frontend = new SalarySuggestRequest("Frontend", "Senior", "BR", null, "Remote", null);

        service.suggest(TENANT, USER, backend);
        service.suggest(TENANT, USER, frontend);

        assertThat(platformSalaryCalls()).isEqualTo(2);
        assertThat(cache.estimatedSize()).isEqualTo(2);
    }

    @Test
    void suggest_invalidRequestCurrency_shortCircuitsBeforeLlm() {
        SalarySuggestRequest req = new SalarySuggestRequest("Backend", "Senior", "BR", null, "Remote", "ZZZ");

        SalarySuggestion result = service.suggest(TENANT, USER, req);

        assertThat(result.source()).isEqualTo(Source.FALLBACK);
        verify(llmRouter, never()).chatClient(isNull(), isNull());
        verify(byokAwareRouter, never()).chatClientForUser(anyLong(), anyLong(), anyString());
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
