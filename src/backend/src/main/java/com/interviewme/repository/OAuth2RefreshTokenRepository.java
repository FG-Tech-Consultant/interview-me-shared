package com.interviewme.repository;

import com.interviewme.model.OAuth2RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OAuth2RefreshTokenRepository extends JpaRepository<OAuth2RefreshToken, Long> {

    Optional<OAuth2RefreshToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("UPDATE OAuth2RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
        + "WHERE t.familyId = :familyId AND t.revokedAt IS NULL")
    int revokeFamily(@Param("familyId") UUID familyId,
                     @Param("now") OffsetDateTime now,
                     @Param("reason") String reason);

    @Modifying
    @Query("UPDATE OAuth2RefreshToken t SET t.revokedAt = :now, t.revokedReason = :reason "
        + "WHERE t.userId = :userId AND t.clientId = :clientId AND t.revokedAt IS NULL")
    int revokeAllForUserAndClient(@Param("userId") Long userId,
                                  @Param("clientId") String clientId,
                                  @Param("now") OffsetDateTime now,
                                  @Param("reason") String reason);
}
