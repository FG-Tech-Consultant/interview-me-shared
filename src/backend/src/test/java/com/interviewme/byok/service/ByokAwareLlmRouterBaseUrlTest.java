package com.interviewme.byok.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.UsageQueryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ByokAwareLlmRouterBaseUrlTest {

    @Mock LlmRouterService llmRouter;
    @Mock UserLlmConfigService configService;
    @Mock ByokLlmClientFactory clientFactory;
    @Mock UsageQueryService usageQueryService;
    @InjectMocks ByokAwareLlmRouter router;

    @Test
    void savedDisallowedBaseUrlIsFlaggedAndSurfacedAsLlmUnavailable() {
        String badUrl = "http://host.docker.internal:3457/v1";
        when(configService.resolveForCall(7L, 3L)).thenReturn(Optional.of(
            new DecryptedByokConfig("custom-openai", "m", badUrl, "k")));
        when(usageQueryService.getMonthlyTokensForUser(7L)).thenReturn(0L);
        when(usageQueryService.getMonthlyCap()).thenReturn(1000L);
        when(clientFactory.build("custom-openai", "m", badUrl, "k"))
            .thenThrow(new ByokBaseUrlNotAllowedException("not allowed"));

        assertThatThrownBy(() -> router.completeForUser(7L, 3L, "JOB_FIT_CHAT", null, null,
                "sys", List.of(new LlmChatMessage("user", "hi"))))
            .isInstanceOf(LlmUnavailableException.class)
            .hasCauseInstanceOf(ByokBaseUrlNotAllowedException.class);

        verify(configService).recordTestResult(7L, false, "BYOK_BASE_URL_NOT_ALLOWED");
        verify(llmRouter, never()).completeWithByokClient(anyLong(), anyLong(), anyString(),
            any(), anyString(), anyString(), any());
    }
}
