package com.interviewme.service;

import com.interviewme.config.NotificationProperties;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

/** Spec 061 — welcome email picks the pt-BR, es or en template from the locale hint. */
class EmailNotificationServiceLocaleTest {

    private JavaMailSender mailSender;
    private ProfileRepository profileRepository;
    private UserRepository userRepository;
    private EmailNotificationService service;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        NotificationProperties props = new NotificationProperties();
        props.setEnabled(true);
        props.setFrom("noreply@interviewme.test");
        props.setBaseUrl("https://example.test/app");
        profileRepository = mock(ProfileRepository.class);
        userRepository = mock(UserRepository.class);
        service = new EmailNotificationService(mailSender, profileRepository, userRepository, props);
    }

    @Test
    void emailLanguage_mapsToTheThreeTemplates() {
        assertThat(EmailNotificationService.emailLanguage("pt-BR")).isEqualTo("pt-BR");
        assertThat(EmailNotificationService.emailLanguage("pt")).isEqualTo("pt-BR");
        assertThat(EmailNotificationService.emailLanguage("es")).isEqualTo("es");
        assertThat(EmailNotificationService.emailLanguage("es-MX")).isEqualTo("es");
        assertThat(EmailNotificationService.emailLanguage("en")).isEqualTo("en");
        assertThat(EmailNotificationService.emailLanguage("fr")).isEqualTo("en");
        assertThat(EmailNotificationService.emailLanguage(null)).isEqualTo("en");
    }

    @Test
    void welcomeEmail_spanish() {
        service.sendWelcomeEmail("new@example.test", "Ana", "es");
        SimpleMailMessage sent = captureSent();
        assertThat(sent.getSubject()).isEqualTo("Bienvenido a Interview Me!");
        assertThat(sent.getText()).startsWith("Hola Ana,").contains("https://example.test/app/dashboard");
    }

    @Test
    void welcomeEmail_portugueseAndEnglishUnchanged() {
        service.sendWelcomeEmail("new@example.test", "Ana", "pt-BR");
        assertThat(captureSent().getSubject()).isEqualTo("Bem-vindo ao Interview Me!");

        setUp();
        service.sendWelcomeEmail("new@example.test", "Ana", "en");
        assertThat(captureSent().getSubject()).isEqualTo("Welcome to Interview Me!");
    }

    // Spec 061 follow-up — the visitor-chat notification goes to the OWNER.
    private void ownerProfile(String ownerLocale) {
        Profile profile = new Profile();
        profile.setId(5L);
        profile.setUserId(9L);
        profile.setFullName("Ana Lima");
        profile.setLocale(ownerLocale);
        User owner = new User();
        owner.setId(9L);
        owner.setEmail("owner@example.test");
        when(profileRepository.findById(5L)).thenReturn(Optional.of(profile));
        when(userRepository.findById(9L)).thenReturn(Optional.of(owner));
    }

    @Test
    void visitorChatNotification_usesTheOwnersLocale_notTheVisitors() {
        ownerProfile("pt-BR");
        service.sendVisitorChatNotification(5L, "Visitor A", "Acme", "Recruiter", "es");
        assertThat(captureSent().getSubject()).isEqualTo("Alguem entrevistou seu perfil no Interview Me!");
    }

    @Test
    void visitorChatNotification_ownerLocaleUnknown_fallsBackToTheVisitorHint() {
        ownerProfile(null);
        service.sendVisitorChatNotification(5L, "Visitor A", "Acme", "Recruiter", "es");
        assertThat(captureSent().getSubject()).isEqualTo("Alguien entrevisto tu perfil en Interview Me!");
    }

    private SimpleMailMessage captureSent() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        return captor.getValue();
    }
}
