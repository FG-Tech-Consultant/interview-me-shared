package com.interviewme.consent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Spec 039 — repository for the append-only {@code consent_record} audit.
 *
 * <p>APPEND-ONLY discipline: the only permitted mutations are the two
 * {@code anonymize*} updates below (forget-me strips subject identifiers but
 * never erases the consent fact). No delete methods — do not add any.
 */
@Repository
public interface ConsentRecordRepository extends JpaRepository<ConsentRecord, Long> {

    /** Once-per-session guard for anonymous chat consent. */
    boolean existsByAnonSessionId(String anonSessionId);

    /** Guard so repeated Google logins don't duplicate the REGISTRATION consent row. */
    boolean existsByUserIdAndConsentType(Long userId, ConsentType consentType);

    /**
     * Forget-me (anonymous subject): strips IP/user-agent and detaches the
     * session id so the row can no longer be correlated with the visitor.
     * Native — consent rows are written across tenant contexts.
     */
    @Modifying
    @Query(value = """
        UPDATE consent_record
           SET ip_address = 'ANONYMIZED', user_agent = 'ANONYMIZED', anon_session_id = NULL
         WHERE anon_session_id IN (:sessionIds)
        """, nativeQuery = true)
    int anonymizeByAnonSessionIds(@Param("sessionIds") List<String> sessionIds);

    /** Forget-me (registered subject): strips IP/user-agent and detaches the user id. */
    @Modifying
    @Query(value = """
        UPDATE consent_record
           SET ip_address = 'ANONYMIZED', user_agent = 'ANONYMIZED', user_id = NULL
         WHERE user_id = :userId
        """, nativeQuery = true)
    int anonymizeByUserId(@Param("userId") Long userId);
}
