package com.interviewme.consent;

import com.interviewme.aichat.observability.ObservabilityErasure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Spec 039 — "forget me" (LGPD Art. 18 / GDPR Art. 17) deletion of a data
 * subject's tracked footprint.
 *
 * <p>Trust model: the subject can only delete what they can PROVE is theirs —
 * anonymous visitors present the session/visitor tokens their own browser
 * holds; registered users act on the verified email from their JWT. There is
 * no email-based deletion for anonymous callers (that would let anyone delete
 * someone else's leads); those requests go through the contact channel
 * documented in the privacy policy.
 *
 * <p>Idempotent: re-running with the same tokens deletes nothing and reports
 * {@code nothingToDelete=true}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ForgetMeService {

    private final ForgetMeRepository forgetMeRepository;
    private final ConsentRecordRepository consentRecordRepository;
    private final ConsentAuditService consentAuditService;
    /**
     * impl/langfuse — traces exported to Langfuse are part of the subject's footprint too.
     * Best-effort and async (the DB deletion above stays the authoritative, transactional
     * part); no-op when Langfuse is disabled.
     */
    private final ObservabilityErasure observabilityErasure;

    /**
     * Anonymous-subject deletion by browser-held tokens.
     *
     * @param sessionTokens chat session tokens (profile chat + job-fit chat)
     * @param visitorTokens optional identify-flow visitor tokens (one per profile slug)
     * @param contactEmail  OPTIONAL, volunteered by the subject for follow-up — the only
     *                      identifier ever stored on a FORGET_ME row, and only by explicit choice
     * @param reason        optional free-text why-are-you-leaving feedback
     */
    @Transactional
    public ForgetMeResult forgetAnon(List<String> sessionTokens, List<String> visitorTokens, String locale,
                                     String contactEmail, String reason) {
        List<String> rawTokens = sanitize(sessionTokens);
        List<UUID> uuidTokens = parseUuids(rawTokens);

        int chatMessages = 0;
        int chatSessions = 0;
        int leads = 0;
        int visits = 0;
        int visitors = 0;
        int consents = 0;
        int ragAudits = 0;

        if (!uuidTokens.isEmpty()) {
            chatMessages = forgetMeRepository.deleteChatMessagesBySessionTokens(uuidTokens);
            leads = forgetMeRepository.deleteLeadsByChatSessionTokens(uuidTokens);
            // Spec 050 — MUST precede the chat_session delete: the rag_audit
            // subquery resolves session ids through chat_session.
            ragAudits = forgetMeRepository.deleteRagAuditBySessionTokens(uuidTokens);
            chatSessions = forgetMeRepository.deleteChatSessionsBySessionTokens(uuidTokens);
            observabilityErasure.eraseChatSessions(uuidTokens.stream().map(UUID::toString).toList());
        }
        if (!rawTokens.isEmpty()) {
            // visitor_session/job_posting_visit key their tokens as text
            forgetMeRepository.deleteVisitorChatLogsBySessionTokens(rawTokens);
            visitors += forgetMeRepository.deleteVisitorSessionsBySessionTokens(rawTokens);
            visits = forgetMeRepository.deleteJobPostingVisitsBySessionTokens(rawTokens);
            consents = consentRecordRepository.anonymizeByAnonSessionIds(rawTokens);
        }
        List<String> visitorTokenList = sanitize(visitorTokens);
        for (String visitorToken : visitorTokenList) {
            VisitorPurge purged = deleteVisitorFamily(forgetMeRepository.findVisitorIdsByToken(visitorToken));
            visitors += purged.visitors();
            ragAudits += purged.ragAudits();
        }
        // Spec 040 — explicit chat-consent rows are keyed by the visitor token
        // (not the chat session token), so anonymize those here as well.
        if (!visitorTokenList.isEmpty()) {
            consents += consentRecordRepository.anonymizeByAnonSessionIds(visitorTokenList);
        }

        ForgetMeResult result = new ForgetMeResult(
            chatSessions, chatMessages, leads, visitors, visits, consents, ragAudits);
        writeProof(result, locale, "anon", contactEmail, reason);
        return result;
    }

    /**
     * Registered-subject deletion: everything the anonymous flow covers (for
     * any tokens the browser still holds) PLUS leads and visitor identities
     * matching the JWT-verified email, and anonymization of the user's own
     * consent rows.
     */
    @Transactional
    public ForgetMeResult forgetLoggedUser(Long userId, String email, List<String> sessionTokens, String locale,
                                           String contactEmail, String reason) {
        List<String> rawTokens = sanitize(sessionTokens);
        List<UUID> uuidTokens = parseUuids(rawTokens);

        int chatMessages = 0;
        int chatSessions = 0;
        int leadsByToken = 0;
        int visits = 0;
        int consents = 0;
        int ragAudits = 0;

        if (!uuidTokens.isEmpty()) {
            chatMessages = forgetMeRepository.deleteChatMessagesBySessionTokens(uuidTokens);
            leadsByToken = forgetMeRepository.deleteLeadsByChatSessionTokens(uuidTokens);
            // Spec 050 — MUST precede the chat_session delete (see repository javadoc).
            ragAudits = forgetMeRepository.deleteRagAuditBySessionTokens(uuidTokens);
            chatSessions = forgetMeRepository.deleteChatSessionsBySessionTokens(uuidTokens);
            observabilityErasure.eraseChatSessions(uuidTokens.stream().map(UUID::toString).toList());
        }
        if (!rawTokens.isEmpty()) {
            forgetMeRepository.deleteVisitorChatLogsBySessionTokens(rawTokens);
            forgetMeRepository.deleteVisitorSessionsBySessionTokens(rawTokens);
            visits = forgetMeRepository.deleteJobPostingVisitsBySessionTokens(rawTokens);
            consents += consentRecordRepository.anonymizeByAnonSessionIds(rawTokens);
        }

        int leads = leadsByToken + forgetMeRepository.deleteLeadsByCandidateEmail(email);
        VisitorPurge purged = deleteVisitorFamily(forgetMeRepository.findVisitorIdsByContactEmail(email));
        int visitors = purged.visitors();
        ragAudits += purged.ragAudits();
        consents += consentRecordRepository.anonymizeByUserId(userId);
        observabilityErasure.eraseSubjects("user", List.of(userId));

        ForgetMeResult result = new ForgetMeResult(
            chatSessions, chatMessages, leads, visitors, visits, consents, ragAudits);
        writeProof(result, locale, "logged_user", contactEmail, reason);
        return result;
    }

    /** Spec 050 — what {@link #deleteVisitorFamily} removed, split by table family. */
    private record VisitorPurge(int visitors, int ragAudits) {
        static final VisitorPurge NONE = new VisitorPurge(0, 0);
    }

    private VisitorPurge deleteVisitorFamily(List<Long> visitorIds) {
        if (visitorIds == null || visitorIds.isEmpty()) {
            return VisitorPurge.NONE;
        }
        forgetMeRepository.deleteVisitorChatLogsByVisitorIds(visitorIds);
        observabilityErasure.eraseSubjects("visitor", visitorIds);
        forgetMeRepository.deleteVisitorSessionsByVisitorIds(visitorIds);
        // Spec 050 — identify-flow audit rows carry the same conversation content.
        int ragAudits = forgetMeRepository.deleteRagAuditByVisitorIds(visitorIds);
        return new VisitorPurge(forgetMeRepository.deleteVisitorsByIds(visitorIds), ragAudits);
    }

    private void writeProof(ForgetMeResult result, String locale, String subjectKind,
                            String contactEmail, String reason) {
        boolean hasFeedback = (contactEmail != null && !contactEmail.isBlank())
            || (reason != null && !reason.isBlank());
        if (result.nothingToDelete() && !hasFeedback) {
            // Idempotent re-run / empty request with no feedback — no proof row,
            // keeps the audit spam-free.
            return;
        }
        try {
            var counts = result.toMetadata();
            counts.put("subjectKind", subjectKind);
            // Volunteered follow-up channel + exit feedback. contactEmail is the
            // one exception to "no identifiers on FORGET_ME rows" — the subject
            // explicitly asked to be contactable about this request.
            if (contactEmail != null && !contactEmail.isBlank()) {
                counts.put("contactEmail", contactEmail.trim());
            }
            if (reason != null && !reason.isBlank()) {
                String trimmed = reason.trim();
                counts.put("reason", trimmed.length() > 1000 ? trimmed.substring(0, 1000) : trimmed);
            }
            consentAuditService.recordForgetMeProof(locale, counts);
        } catch (Exception ex) {
            // Proof write is best-effort — the deletion itself must not roll back.
            log.warn("Forget-me proof write failed: {}", ex.getMessage());
        }
    }

    private static List<String> sanitize(List<String> tokens) {
        if (tokens == null) {
            return List.of();
        }
        return tokens.stream()
            .filter(t -> t != null && !t.isBlank())
            .map(String::trim)
            .distinct()
            .limit(50) // hard cap — a browser holds a handful of sessions, not hundreds
            .toList();
    }

    private static List<UUID> parseUuids(List<String> tokens) {
        List<UUID> uuids = new ArrayList<>();
        for (String t : tokens) {
            try {
                uuids.add(UUID.fromString(t));
            } catch (IllegalArgumentException ignored) {
                // non-UUID tokens only target the text-keyed tables
            }
        }
        return uuids;
    }
}
