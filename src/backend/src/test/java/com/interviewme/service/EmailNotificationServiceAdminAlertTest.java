package com.interviewme.service;

import com.interviewme.config.NotificationProperties;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Spec 048 follow-up (2026-09-28) — every admin alert must say which environment
 * sent it. A DEV load-test "LLM provider is failing" alert was mistaken for PROD
 * because subject and body were identical across environments.
 */
class EmailNotificationServiceAdminAlertTest {

    private static final String SUBJECT = "LLM provider failure — openai (SERVER)";
    private static final String BODY = """
        LLM provider is failing.

        Provider: openai
        Category: SERVER
        """;

    private JavaMailSender mailSender;
    private NotificationProperties props;
    private EmailNotificationService service;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        props = new NotificationProperties();
        props.setEnabled(true);
        props.setFrom("noreply@interviewme.test");
        props.setAdminTo("admin@interviewme.test");
        service = new EmailNotificationService(
            mailSender, mock(ProfileRepository.class), mock(UserRepository.class), props);
    }

    @Test
    void prodAlertIsStampedInSubjectAndBody() {
        ReflectionTestUtils.setField(service, "envName", "prod");

        assertThat(service.sendAdminAlert(SUBJECT, BODY)).isTrue();

        SimpleMailMessage sent = captureSent();
        assertThat(sent.getSubject()).isEqualTo("[Interview Me ALERT] [PROD] " + SUBJECT);
        assertThat(sent.getText()).startsWith("Environment: prod\n\n" + BODY);
        assertThat(sent.getText()).endsWith("--\nInterview Me - automated operational alert\n");
        assertThat(sent.getTo()).containsExactly("admin@interviewme.test");
    }

    @Test
    void devAlertIsStampedInSubjectAndBody() {
        ReflectionTestUtils.setField(service, "envName", "dev");

        service.sendAdminAlert(SUBJECT, BODY);

        SimpleMailMessage sent = captureSent();
        assertThat(sent.getSubject()).startsWith("[Interview Me ALERT] [DEV] ");
        assertThat(sent.getText()).startsWith("Environment: dev\n\n");
    }

    /** A misconfigured (blank) name must still yield a visible, honest label rather than "[]". */
    @Test
    void blankEnvNameFallsBackToUnknown() {
        ReflectionTestUtils.setField(service, "envName", "  ");

        service.sendAdminAlert(SUBJECT, BODY);

        SimpleMailMessage sent = captureSent();
        assertThat(sent.getSubject()).startsWith("[Interview Me ALERT] [UNKNOWN] ");
        assertThat(sent.getText()).startsWith("Environment: unknown\n\n");
    }

    @Test
    void disabledNotificationsSendNothing() {
        props.setEnabled(false);
        ReflectionTestUtils.setField(service, "envName", "prod");

        assertThat(service.sendAdminAlert(SUBJECT, BODY)).isFalse();

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    private SimpleMailMessage captureSent() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        return captor.getValue();
    }
}
