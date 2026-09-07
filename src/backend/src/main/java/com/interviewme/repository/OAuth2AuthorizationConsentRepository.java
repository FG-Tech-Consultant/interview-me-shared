package com.interviewme.repository;

import com.interviewme.model.OAuth2AuthorizationConsent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OAuth2AuthorizationConsentRepository extends JpaRepository<OAuth2AuthorizationConsent, Long> {

    Optional<OAuth2AuthorizationConsent> findByUserIdAndClientId(Long userId, String clientId);

    @Query("SELECT c FROM OAuth2AuthorizationConsent c "
        + "WHERE c.userId = :userId AND c.tenantId = :tenantId AND c.revokedAt IS NULL "
        + "AND (c.expiresAt IS NULL OR c.expiresAt > :now)")
    List<OAuth2AuthorizationConsent> findActiveForUser(@Param("userId") Long userId,
                                                       @Param("tenantId") Long tenantId,
                                                       @Param("now") OffsetDateTime now);
}
