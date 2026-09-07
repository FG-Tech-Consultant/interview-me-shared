package com.interviewme.consent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * Spec 039 — deletion queries backing the forget-me flow.
 *
 * <p>All queries are native and deliberately NOT tenant-scoped: forget-me is
 * SUBJECT-scoped, not tenant-scoped. A visitor's chat sessions can span
 * multiple tenants (they chatted with several candidates' profiles), and the
 * subject proves ownership by presenting the session/visitor tokens only
 * their browser holds (or, for registered users, the email from their JWT).
 * This is a data-subject-rights path (LGPD Art. 18 / Constitution P18-adjacent
 * exception), never an authorized read of cross-tenant data — every method is
 * a DELETE (or id-projection feeding a DELETE) and returns counts only.
 *
 * <p>Callers MUST guard against empty lists — {@code IN ()} is invalid SQL.
 */
@Repository
public interface ForgetMeRepository extends JpaRepository<ConsentRecord, Long> {

    // --- chat family (chat_session.session_token is UUID) ---

    @Modifying
    @Query(value = """
        DELETE FROM chat_message
         WHERE session_id IN (SELECT id FROM chat_session WHERE session_token IN (:tokens))
        """, nativeQuery = true)
    int deleteChatMessagesBySessionTokens(@Param("tokens") List<UUID> tokens);

    @Modifying
    @Query(value = "DELETE FROM chat_session WHERE session_token IN (:tokens)", nativeQuery = true)
    int deleteChatSessionsBySessionTokens(@Param("tokens") List<UUID> tokens);

    // --- RAG audit (spec 043 rows carry the conversation itself) ---

    /**
     * Spec 050 — {@code rag_audit.question} plus the {@code trace} jsonb hold the
     * visitor's raw question, the retrieved candidate context, the conversation
     * history and the final answer. Forget-me missed this table entirely until
     * spec 050, leaving a complete copy of a "deleted" conversation behind.
     *
     * <p>MUST run BEFORE {@link #deleteChatSessionsBySessionTokens} — the subquery
     * resolves session ids through {@code chat_session}, which that call removes.
     */
    @Modifying
    @Query(value = """
        DELETE FROM rag_audit
         WHERE session_id IN (SELECT id FROM chat_session WHERE session_token IN (:tokens))
        """, nativeQuery = true)
    int deleteRagAuditBySessionTokens(@Param("tokens") List<UUID> tokens);

    /** Spec 050 — identify-flow rows, keyed straight off the visitor id. */
    @Modifying
    @Query(value = "DELETE FROM rag_audit WHERE visitor_id IN (:visitorIds)", nativeQuery = true)
    int deleteRagAuditByVisitorIds(@Param("visitorIds") List<Long> visitorIds);

    // --- leads (job_application.chat_session_token is UUID) ---

    @Modifying
    @Query(value = "DELETE FROM job_application WHERE chat_session_token IN (:tokens)", nativeQuery = true)
    int deleteLeadsByChatSessionTokens(@Param("tokens") List<UUID> tokens);

    @Modifying
    @Query(value = "DELETE FROM job_application WHERE lower(candidate_email) = lower(:email)", nativeQuery = true)
    int deleteLeadsByCandidateEmail(@Param("email") String email);

    // --- visitor family (identify-flow PII; string tokens) ---

    @Query(value = "SELECT id FROM visitor WHERE visitor_token = :token", nativeQuery = true)
    List<Long> findVisitorIdsByToken(@Param("token") String token);

    @Query(value = "SELECT id FROM visitor WHERE lower(contact_email) = lower(:email)", nativeQuery = true)
    List<Long> findVisitorIdsByContactEmail(@Param("email") String email);

    @Modifying
    @Query(value = """
        DELETE FROM visitor_chat_log
         WHERE visitor_session_id IN (SELECT id FROM visitor_session WHERE visitor_id IN (:visitorIds))
        """, nativeQuery = true)
    int deleteVisitorChatLogsByVisitorIds(@Param("visitorIds") List<Long> visitorIds);

    @Modifying
    @Query(value = "DELETE FROM visitor_session WHERE visitor_id IN (:visitorIds)", nativeQuery = true)
    int deleteVisitorSessionsByVisitorIds(@Param("visitorIds") List<Long> visitorIds);

    @Modifying
    @Query(value = "DELETE FROM visitor WHERE id IN (:visitorIds)", nativeQuery = true)
    int deleteVisitorsByIds(@Param("visitorIds") List<Long> visitorIds);

    // --- visitor sessions keyed directly by chat session token (string) ---

    @Modifying
    @Query(value = """
        DELETE FROM visitor_chat_log
         WHERE visitor_session_id IN (SELECT id FROM visitor_session WHERE session_token IN (:tokens))
        """, nativeQuery = true)
    int deleteVisitorChatLogsBySessionTokens(@Param("tokens") List<String> tokens);

    @Modifying
    @Query(value = "DELETE FROM visitor_session WHERE session_token IN (:tokens)", nativeQuery = true)
    int deleteVisitorSessionsBySessionTokens(@Param("tokens") List<String> tokens);

    // --- anonymous page-visit log (string tokens) ---

    @Modifying
    @Query(value = "DELETE FROM job_posting_visit WHERE session_token IN (:tokens)", nativeQuery = true)
    int deleteJobPostingVisitsBySessionTokens(@Param("tokens") List<String> tokens);
}
