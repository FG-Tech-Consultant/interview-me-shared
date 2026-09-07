package com.interviewme.security.jwk;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OAuth2SigningKeyRepository extends JpaRepository<OAuth2SigningKey, Long> {

    /**
     * Returns the row currently signing tokens. Partial unique index in
     * Liquibase guarantees at most one row matches.
     */
    Optional<OAuth2SigningKey> findFirstByStatus(String status);

    /**
     * Returns ACTIVE + PREVIOUS rows for JWKS publication (verifier set).
     * RETIRED rows are excluded — verifiers must not accept tokens whose
     * kid points at a retired key.
     */
    List<OAuth2SigningKey> findByStatusIn(List<String> statuses);

    Optional<OAuth2SigningKey> findByKid(String kid);

    /**
     * PREVIOUS rows whose retirement window has elapsed. Driven by the
     * scheduler at 03:00 UTC and by manual rotations.
     */
    List<OAuth2SigningKey> findByStatusAndRetiredAtBefore(String status, OffsetDateTime cutoff);
}
