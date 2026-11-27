package com.interviewme.listener;

import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.service.EmailNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Spec 048 — the LLM failure alert must go through
 * {@link EmailNotificationService#sendAdminAlert}, which is where the
 * environment stamp ([PROD]/[DEV] + "Environment:" line) is applied. Sending
 * through any other path would silently drop that stamp.
 */
class LlmFailureAlertListenerTest {

    private EmailNotificationService emailNotificationService;
    private LlmFailureAlertListener listener;

    @BeforeEach
    void setUp() {
        emailNotificationService = mock(EmailNotificationService.class);
        listener = new LlmFailureAlertListener(emailNotificationService);
        ReflectionTestUtils.setField(listener, "failureThreshold", 3);
        ReflectionTestUtils.setField(listener, "windowMinutes", 5L);
        ReflectionTestUtils.setField(listener, "cooldownMinutes", 30L);
    }

    @Test
    void severeFailureAlertsThroughSendAdminAlertWithProviderLine() {
        listener.onProviderFailure(new LlmProviderFailureEvent(
            "openai", "claude-sonnet-5", LlmErrorCategory.AUTH, "401 Unauthorized", false, Instant.now()));

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailNotificationService).sendAdminAlert(subject.capture(), body.capture());

        // No env stamp here on purpose: the listener supplies incident-only content,
        // the shared helper adds "[ENV]" + "Environment:".
        assertThat(subject.getValue()).isEqualTo("LLM provider failure — openai (AUTH)");
        assertThat(body.getValue())
            .startsWith("LLM provider is failing.")
            .contains("Provider: openai")
            .contains("Category: AUTH")
            .contains("Trigger: severe failure (AUTH)");
    }

    @Test
    void serverErrorsAlertOnlyAfterThresholdInsideWindow() {
        Instant now = Instant.now();
        for (int i = 0; i < 2; i++) {
            listener.onProviderFailure(new LlmProviderFailureEvent(
                "openai", "m", LlmErrorCategory.SERVER, "502", false, now));
        }
        verify(emailNotificationService, never()).sendAdminAlert(anyString(), anyString());

        listener.onProviderFailure(new LlmProviderFailureEvent(
            "openai", "m", LlmErrorCategory.SERVER, "502", false, now));

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailNotificationService).sendAdminAlert(anyString(), body.capture());
        assertThat(body.getValue()).contains("Trigger: 3 failures in 5min");
    }
}
