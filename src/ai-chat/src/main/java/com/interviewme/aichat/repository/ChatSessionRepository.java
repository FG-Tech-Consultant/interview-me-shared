package com.interviewme.aichat.repository;

import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.model.ChatSessionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {

    Optional<ChatSession> findBySessionTokenAndStatus(UUID sessionToken, ChatSessionStatus status);

    Optional<ChatSession> findBySessionToken(UUID sessionToken);

    long countByTenantIdAndCreatedAtAfter(Long tenantId, Instant after);

    long countByTenantIdAndCreatedAtBetween(Long tenantId, Instant start, Instant end);

    /**
     * Wave 36 / job metrics — count distinct chat sessions scoped to a
     * job where the candidate engaged at least {@code minMessages}
     * messages. Tenant-scoped explicitly to prevent cross-tenant counts
     * even if a session_token leaks.
     *
     * <p>Migration 20260507050103 split the overloaded {@code profile_id}
     * column into proper {@code profile_id} + {@code job_id} columns.
     * This query now reads {@link ChatSession#jobId} (the typed anchor for
     * JobFit / Application flows) instead of the previous overloaded
     * {@code profileId}-as-jobId hack.</p>
     */
    @Query("SELECT COUNT(cs) FROM ChatSession cs " +
           "WHERE cs.jobId = :jobId AND cs.tenantId = :tenantId " +
           "AND cs.messageCount >= :minMessages")
    long countInterviewsByJobAndTenant(
        @Param("jobId") Long jobId,
        @Param("tenantId") Long tenantId,
        @Param("minMessages") int minMessages);
}
