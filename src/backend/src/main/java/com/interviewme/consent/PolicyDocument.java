package com.interviewme.consent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Spec 040 — a versioned legal document (Terms / Privacy).
 *
 * <p>Data-driven versioning (replaces the single hardcoded
 * {@code LegalProperties.termsVersion} constant for the consent gate): the
 * "current" version of a type is the row with the highest {@code version}, and
 * a bump is an INSERT of a higher-version row — rows are never updated. The
 * document BODY still lives in the frontend legal pages; this table is the
 * authoritative version ledger the consent gate validates against.
 */
@Entity
@Table(name = "policy_document")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PolicyDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 20)
    private PolicyType type;

    /** Monotonic per type; the max is the version currently in force. */
    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "effective_from")
    private LocalDate effectiveFrom;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;
}
