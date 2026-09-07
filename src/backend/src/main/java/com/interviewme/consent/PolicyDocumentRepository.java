package com.interviewme.consent;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Spec 040 — read access to the versioned {@code policy_document} ledger.
 *
 * <p>"Current version" is a query, not a constant: {@code findFirstBy…Desc}.
 * New versions arrive via Liquibase INSERTs, so no write methods are exposed.
 */
@Repository
public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, Long> {

    /** The version currently in force for a type (highest version). */
    Optional<PolicyDocument> findFirstByTypeOrderByVersionDesc(PolicyType type);

    /** A specific historical version (used to verify a submitted acceptance). */
    Optional<PolicyDocument> findByTypeAndVersion(PolicyType type, Integer version);

    /** All current-version rows (one per type) for the public metadata endpoint. */
    List<PolicyDocument> findAllByOrderByTypeAscVersionDesc();
}
