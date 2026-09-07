package com.interviewme.consent;

import com.interviewme.config.LegalProperties;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 039 — consent audit writes: registration consent (idempotent per user),
 * anon-chat consent (idempotent per session token), forget-me proof rows.
 */
@ExtendWith(MockitoExtension.class)
class ConsentAuditServiceTest {

    @Mock
    private ConsentRecordRepository consentRecordRepository;

    @Mock
    private UserRepository userRepository;

    @Spy
    private LegalProperties legalProperties = new LegalProperties();

    @InjectMocks
    private ConsentAuditService consentAuditService;

    private User user(long id, long tenantId) {
        User u = new User();
        u.setId(id);
        u.setTenantId(tenantId);
        u.setEmail("subject@example.com");
        return u;
    }

    @Test
    void registrationConsent_savesRowWithServerStampedVersionAndSubject() {
        when(userRepository.findByEmail("subject@example.com")).thenReturn(Optional.of(user(7L, 3L)));
        when(consentRecordRepository.existsByUserIdAndConsentType(7L, ConsentType.REGISTRATION)).thenReturn(false);

        consentAuditService.recordRegistrationConsent("subject@example.com",
            "203.0.113.9", "Mozilla/5.0", "pt-BR", Map.of("method", "google_oauth"));

        ArgumentCaptor<ConsentRecord> captor = ArgumentCaptor.forClass(ConsentRecord.class);
        verify(consentRecordRepository).save(captor.capture());
        ConsentRecord saved = captor.getValue();
        assertThat(saved.getConsentType()).isEqualTo(ConsentType.REGISTRATION);
        assertThat(saved.getTermsVersion()).isEqualTo(legalProperties.getTermsVersion());
        assertThat(saved.getUserId()).isEqualTo(7L);
        assertThat(saved.getTenantId()).isEqualTo(3L);
        assertThat(saved.getIpAddress()).isEqualTo("203.0.113.9");
        assertThat(saved.getLocale()).isEqualTo("pt-BR");
        assertThat(saved.getMetadata()).containsEntry("method", "google_oauth");
    }

    @Test
    void registrationConsent_idempotentPerUser_repeatGoogleLoginDoesNotDuplicate() {
        when(userRepository.findByEmail("subject@example.com")).thenReturn(Optional.of(user(7L, 3L)));
        when(consentRecordRepository.existsByUserIdAndConsentType(7L, ConsentType.REGISTRATION)).thenReturn(true);

        consentAuditService.recordRegistrationConsent("subject@example.com", "ip", "ua", "en", null);

        verify(consentRecordRepository, never()).save(any());
    }

    @Test
    void registrationConsent_unknownUser_skipsSilently() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        consentAuditService.recordRegistrationConsent("ghost@example.com", "ip", "ua", "en", null);

        verify(consentRecordRepository, never()).save(any());
    }

    @Test
    void anonChatConsent_savedOncePerSessionToken() {
        when(consentRecordRepository.existsByAnonSessionId("token-1")).thenReturn(false);

        consentAuditService.recordAnonChatConsentIfAbsent("token-1", 5L,
            "198.51.100.1", "UA", "en", "profile_chat:jane");

        ArgumentCaptor<ConsentRecord> captor = ArgumentCaptor.forClass(ConsentRecord.class);
        verify(consentRecordRepository).save(captor.capture());
        assertThat(captor.getValue().getConsentType()).isEqualTo(ConsentType.ANON_CHAT);
        assertThat(captor.getValue().getAnonSessionId()).isEqualTo("token-1");
        assertThat(captor.getValue().getMetadata()).containsEntry("surface", "profile_chat:jane");
    }

    @Test
    void anonChatConsent_secondMessageSameSession_noDuplicate() {
        when(consentRecordRepository.existsByAnonSessionId("token-1")).thenReturn(true);

        consentAuditService.recordAnonChatConsentIfAbsent("token-1", 5L, "ip", "ua", "en", "job_fit_chat:x");

        verify(consentRecordRepository, never()).save(any());
    }

    @Test
    void anonChatConsent_blankToken_skips() {
        consentAuditService.recordAnonChatConsentIfAbsent("  ", 5L, "ip", "ua", "en", "s");
        consentAuditService.recordAnonChatConsentIfAbsent(null, 5L, "ip", "ua", "en", "s");

        verify(consentRecordRepository, never()).save(any());
    }

    // --- Spec 040: explicit consent gate ---

    @Test
    void explicitAnonChatConsent_savesRowWithVersionsAndMethodTag() {
        when(consentRecordRepository.existsByAnonSessionId("vtok-9")).thenReturn(false);

        boolean written = consentAuditService.recordExplicitAnonChatConsent(
            "vtok-9", 5L, "203.0.113.5", "UA", "pt-BR", "profile_chat:jane", 2, 3);

        assertThat(written).isTrue();
        ArgumentCaptor<ConsentRecord> captor = ArgumentCaptor.forClass(ConsentRecord.class);
        verify(consentRecordRepository).save(captor.capture());
        ConsentRecord saved = captor.getValue();
        assertThat(saved.getConsentType()).isEqualTo(ConsentType.ANON_CHAT);
        assertThat(saved.getAnonSessionId()).isEqualTo("vtok-9");
        assertThat(saved.getTermsVersion()).isEqualTo("2");
        assertThat(saved.getMetadata()).containsEntry("method", "explicit_gate");
        assertThat(saved.getMetadata()).containsEntry("termsVersion", 2);
        assertThat(saved.getMetadata()).containsEntry("privacyVersion", 3);
        assertThat(saved.getMetadata()).containsEntry("surface", "profile_chat:jane");
    }

    @Test
    void explicitAnonChatConsent_idempotentPerVisitorToken() {
        when(consentRecordRepository.existsByAnonSessionId("vtok-9")).thenReturn(true);

        boolean written = consentAuditService.recordExplicitAnonChatConsent(
            "vtok-9", 5L, "ip", "ua", "en", "profile_chat:jane", 1, 1);

        assertThat(written).isFalse();
        verify(consentRecordRepository, never()).save(any());
    }

    @Test
    void hasAnonChatConsent_reflectsRepositoryAndShortCircuitsBlank() {
        when(consentRecordRepository.existsByAnonSessionId("vtok-1")).thenReturn(true);

        assertThat(consentAuditService.hasAnonChatConsent("vtok-1")).isTrue();
        assertThat(consentAuditService.hasAnonChatConsent("  ")).isFalse();
        assertThat(consentAuditService.hasAnonChatConsent(null)).isFalse();
    }

    @Test
    void forgetMeProof_carriesNoSubjectIdentifiers() {
        consentAuditService.recordForgetMeProof("en", Map.of("deletedLeads", 2));

        ArgumentCaptor<ConsentRecord> captor = ArgumentCaptor.forClass(ConsentRecord.class);
        verify(consentRecordRepository).save(captor.capture());
        ConsentRecord proof = captor.getValue();
        assertThat(proof.getConsentType()).isEqualTo(ConsentType.FORGET_ME);
        assertThat(proof.getIpAddress()).isNull();
        assertThat(proof.getUserAgent()).isNull();
        assertThat(proof.getUserId()).isNull();
        assertThat(proof.getAnonSessionId()).isNull();
        assertThat(proof.getMetadata()).containsEntry("deletedLeads", 2);
    }

    @Test
    void longHeaders_truncatedToColumnLimits() {
        when(userRepository.findByEmail("subject@example.com")).thenReturn(Optional.of(user(7L, 3L)));
        when(consentRecordRepository.existsByUserIdAndConsentType(7L, ConsentType.REGISTRATION)).thenReturn(false);

        consentAuditService.recordRegistrationConsent("subject@example.com",
            "x".repeat(100), "y".repeat(1000), "pt-BR,pt;q=0.9,en;q=0.8", null);

        ArgumentCaptor<ConsentRecord> captor = ArgumentCaptor.forClass(ConsentRecord.class);
        verify(consentRecordRepository).save(captor.capture());
        assertThat(captor.getValue().getIpAddress()).hasSize(45);
        assertThat(captor.getValue().getUserAgent()).hasSize(500);
        assertThat(captor.getValue().getLocale()).hasSize(10);
    }
}
