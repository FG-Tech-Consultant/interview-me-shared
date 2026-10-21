package com.interviewme.consent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 039 — forget-me deletion: token-scoped deletes, email-scoped deletes for
 * registered subjects, consent anonymization, idempotency, proof-row policy.
 */
@ExtendWith(MockitoExtension.class)
class ForgetMeServiceTest {

    @Mock
    private ForgetMeRepository forgetMeRepository;

    @Mock
    private ConsentRecordRepository consentRecordRepository;

    @Mock
    private ConsentAuditService consentAuditService;

    /** impl/langfuse — trace erasure port (Langfuse); verified, never executed here. */
    @Mock
    private com.interviewme.aichat.observability.ObservabilityErasure observabilityErasure;

    @InjectMocks
    private ForgetMeService forgetMeService;

    private static final String TOKEN = "0f4b3c2a-1111-2222-3333-444455556666";

    @Test
    void forgetAnon_deletesChatLeadsVisitsAndAnonymizesConsents() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));
        when(forgetMeRepository.deleteChatMessagesBySessionTokens(uuids)).thenReturn(12);
        when(forgetMeRepository.deleteLeadsByChatSessionTokens(uuids)).thenReturn(1);
        when(forgetMeRepository.deleteChatSessionsBySessionTokens(uuids)).thenReturn(2);
        when(forgetMeRepository.deleteJobPostingVisitsBySessionTokens(List.of(TOKEN))).thenReturn(3);
        when(consentRecordRepository.anonymizeByAnonSessionIds(List.of(TOKEN))).thenReturn(2);

        ForgetMeResult result = forgetMeService.forgetAnon(List.of(TOKEN), null, "en", null, null);

        assertThat(result.deletedChatMessages()).isEqualTo(12);
        assertThat(result.deletedChatSessions()).isEqualTo(2);
        assertThat(result.deletedLeads()).isEqualTo(1);
        assertThat(result.deletedVisits()).isEqualTo(3);
        assertThat(result.anonymizedConsents()).isEqualTo(2);
        assertThat(result.nothingToDelete()).isFalse();
        verify(consentAuditService).recordForgetMeProof(eq("en"), any());
    }

    @Test
    void forgetAnon_noTokens_nothingToDelete_noProofRow() {
        ForgetMeResult result = forgetMeService.forgetAnon(List.of(), null, "en", null, null);

        assertThat(result.nothingToDelete()).isTrue();
        // Empty request must not touch the DB (IN () guard) nor spam proof rows.
        verify(forgetMeRepository, never()).deleteChatMessagesBySessionTokens(anyList());
        verify(consentAuditService, never()).recordForgetMeProof(anyString(), any());
    }

    @Test
    void forgetAnon_secondRun_idempotent_reportsNothingToDelete() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));
        when(forgetMeRepository.deleteChatMessagesBySessionTokens(uuids)).thenReturn(0);
        when(forgetMeRepository.deleteLeadsByChatSessionTokens(uuids)).thenReturn(0);
        when(forgetMeRepository.deleteChatSessionsBySessionTokens(uuids)).thenReturn(0);
        when(forgetMeRepository.deleteJobPostingVisitsBySessionTokens(List.of(TOKEN))).thenReturn(0);
        when(consentRecordRepository.anonymizeByAnonSessionIds(List.of(TOKEN))).thenReturn(0);

        ForgetMeResult result = forgetMeService.forgetAnon(List.of(TOKEN), null, "en", null, null);

        assertThat(result.nothingToDelete()).isTrue();
        verify(consentAuditService, never()).recordForgetMeProof(anyString(), any());
    }

    @Test
    void forgetAnon_nonUuidTokens_onlyTargetTextKeyedTables() {
        String weird = "not-a-uuid";

        when(forgetMeRepository.deleteJobPostingVisitsBySessionTokens(List.of(weird))).thenReturn(1);
        when(consentRecordRepository.anonymizeByAnonSessionIds(List.of(weird))).thenReturn(0);

        ForgetMeResult result = forgetMeService.forgetAnon(List.of(weird), null, "en", null, null);

        // UUID-keyed tables must never see an unparseable token
        verify(forgetMeRepository, never()).deleteChatMessagesBySessionTokens(anyList());
        assertThat(result.deletedVisits()).isEqualTo(1);
    }

    @Test
    void forgetAnon_visitorToken_deletesVisitorFamily() {
        when(forgetMeRepository.findVisitorIdsByToken("vtok")).thenReturn(List.of(9L));
        when(forgetMeRepository.deleteVisitorsByIds(List.of(9L))).thenReturn(1);

        ForgetMeResult result = forgetMeService.forgetAnon(null, List.of("vtok"), "pt-BR", null, null);

        verify(forgetMeRepository).deleteVisitorChatLogsByVisitorIds(List.of(9L));
        verify(forgetMeRepository).deleteVisitorSessionsByVisitorIds(List.of(9L));
        assertThat(result.deletedVisitors()).isEqualTo(1);
    }

    @Test
    void forgetLoggedUser_deletesByVerifiedEmailAndAnonymizesByUserId() {
        when(forgetMeRepository.deleteLeadsByCandidateEmail("user@example.com")).thenReturn(2);
        when(forgetMeRepository.findVisitorIdsByContactEmail("user@example.com")).thenReturn(List.of(4L));
        when(forgetMeRepository.deleteVisitorsByIds(List.of(4L))).thenReturn(1);
        when(consentRecordRepository.anonymizeByUserId(11L)).thenReturn(1);

        ForgetMeResult result = forgetMeService.forgetLoggedUser(11L, "user@example.com", null, "en", null, null);

        assertThat(result.deletedLeads()).isEqualTo(2);
        assertThat(result.deletedVisitors()).isEqualTo(1);
        assertThat(result.anonymizedConsents()).isEqualTo(1);
        verify(consentAuditService).recordForgetMeProof(eq("en"), any());
    }

    @Test
    void forgetAnon_nothingDeletedButFeedbackGiven_writesProofWithFeedback() {
        forgetMeService.forgetAnon(List.of(), null, "en", "comeback@example.com", "too many emails");

        org.mockito.ArgumentCaptor<Map<String, Object>> captor =
            org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(consentAuditService).recordForgetMeProof(eq("en"), captor.capture());
        assertThat(captor.getValue())
            .containsEntry("contactEmail", "comeback@example.com")
            .containsEntry("reason", "too many emails");
    }

    @Test
    void proofMetadata_containsAllCounts() {
        ForgetMeResult result = new ForgetMeResult(1, 2, 3, 4, 5, 6, 7);
        Map<String, Object> metadata = result.toMetadata();
        assertThat(metadata)
            .containsEntry("deletedChatSessions", 1)
            .containsEntry("deletedChatMessages", 2)
            .containsEntry("deletedLeads", 3)
            .containsEntry("deletedVisitors", 4)
            .containsEntry("deletedVisits", 5)
            .containsEntry("anonymizedConsents", 6)
            .containsEntry("deletedRagAudits", 7);
    }

    // ------------------------------------------------------------------
    // Spec 050 — rag_audit was missing from forget-me entirely. Its `question`
    // column and `trace` jsonb hold the visitor's raw question, the retrieved
    // candidate context, the conversation history and the answer, so a "deleted"
    // conversation was leaving a complete copy behind.
    // ------------------------------------------------------------------

    @Test
    void forgetAnon_deletesRagAuditRowsForTheSession() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));
        when(forgetMeRepository.deleteRagAuditBySessionTokens(uuids)).thenReturn(7);

        ForgetMeResult result = forgetMeService.forgetAnon(List.of(TOKEN), null, "en", null, null);

        assertThat(result.deletedRagAudits()).isEqualTo(7);
        assertThat(result.nothingToDelete()).isFalse();
    }

    /**
     * The rag_audit delete resolves session ids through a subquery on chat_session, so
     * it MUST run before those sessions are removed. Reversing the order silently
     * deletes nothing and leaves the audit copy behind — exactly the bug being fixed.
     */
    @Test
    void forgetAnon_deletesRagAuditBeforeChatSessions() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));

        forgetMeService.forgetAnon(List.of(TOKEN), null, "en", null, null);

        InOrder inOrder = inOrder(forgetMeRepository);
        inOrder.verify(forgetMeRepository).deleteRagAuditBySessionTokens(uuids);
        inOrder.verify(forgetMeRepository).deleteChatSessionsBySessionTokens(uuids);
    }

    @Test
    void forgetAnon_visitorToken_deletesRagAuditForThatVisitor() {
        when(forgetMeRepository.findVisitorIdsByToken("vtok")).thenReturn(List.of(9L));
        when(forgetMeRepository.deleteRagAuditByVisitorIds(List.of(9L))).thenReturn(3);

        ForgetMeResult result = forgetMeService.forgetAnon(null, List.of("vtok"), "pt-BR", null, null);

        verify(forgetMeRepository).deleteRagAuditByVisitorIds(List.of(9L));
        assertThat(result.deletedRagAudits()).isEqualTo(3);
    }

    @Test
    void forgetLoggedUser_deletesRagAuditBySessionAndByVisitorIdentity() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));
        when(forgetMeRepository.deleteRagAuditBySessionTokens(uuids)).thenReturn(4);
        when(forgetMeRepository.findVisitorIdsByContactEmail("user@example.com")).thenReturn(List.of(4L));
        when(forgetMeRepository.deleteRagAuditByVisitorIds(List.of(4L))).thenReturn(2);

        ForgetMeResult result = forgetMeService.forgetLoggedUser(
            11L, "user@example.com", List.of(TOKEN), "en", null, null);

        assertThat(result.deletedRagAudits()).isEqualTo(6);
    }

    /**
     * A request that removed nothing but audit rows still counts as a deletion — it must
     * not be reported as idempotent-noop, and it must still write a proof row.
     */
    @Test
    void forgetAnon_onlyRagAuditDeleted_isNotNothingToDelete() {
        List<UUID> uuids = List.of(UUID.fromString(TOKEN));
        when(forgetMeRepository.deleteRagAuditBySessionTokens(uuids)).thenReturn(1);

        ForgetMeResult result = forgetMeService.forgetAnon(List.of(TOKEN), null, "en", null, null);

        assertThat(result.nothingToDelete()).isFalse();
        verify(consentAuditService).recordForgetMeProof(eq("en"), any());
    }

    // ---------------------------------------------------------------- impl/langfuse

    @Test
    void forgetAnon_alsoErasesTheSessionsAndVisitorTracesInLangfuse() {
        when(forgetMeRepository.findVisitorIdsByToken("vtok")).thenReturn(List.of(9L));

        forgetMeService.forgetAnon(List.of(TOKEN), List.of("vtok"), "pt-BR", null, null);

        verify(observabilityErasure).eraseChatSessions(List.of(TOKEN));
        verify(observabilityErasure).eraseSubjects("visitor", List.of(9L));
    }

    @Test
    void forgetLoggedUser_alsoErasesTheUsersTracesInLangfuse() {
        when(forgetMeRepository.findVisitorIdsByContactEmail("user@example.com")).thenReturn(List.of());

        forgetMeService.forgetLoggedUser(11L, "user@example.com", null, "en", null, null);

        verify(observabilityErasure).eraseSubjects("user", List.of(11L));
        verify(observabilityErasure, never()).eraseChatSessions(anyList());
    }
}
