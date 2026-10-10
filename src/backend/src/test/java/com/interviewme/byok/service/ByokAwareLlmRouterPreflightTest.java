package com.interviewme.byok.service;

import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Characterization: a BYOK config whose client cannot be built (unknown provider, missing
 * custom base URL) fails BEFORE the provider call and does NOT mark the stored config as
 * FAILED — the pre-053 order (client construction sat outside the try).
 */
class ByokAwareLlmRouterPreflightTest {

    @Test
    void unbuildableConfigPropagatesWithoutRecordingAFailure() {
        LlmRouterService router = mock(LlmRouterService.class);
        UserLlmConfigService configs = mock(UserLlmConfigService.class);
        UsageQueryService usage = mock(UsageQueryService.class);
        when(usage.getMonthlyTokensForUser(7L)).thenReturn(0L);
        when(usage.getMonthlyCap()).thenReturn(1_000L);
        when(configs.resolveForCall(7L, 1L)).thenReturn(Optional.of(
                new DecryptedByokConfig("custom-openai", "m", null, "k")));

        ByokAwareLlmRouter byok = new ByokAwareLlmRouter(router, configs, usage);

        assertThatThrownBy(() -> byok.completeForUser(7L, 1L, "KIND", null, null, "sys", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(configs, never()).recordTestResult(anyLong(), anyBoolean(), any());
        verifyNoInteractions(router);
    }
}
