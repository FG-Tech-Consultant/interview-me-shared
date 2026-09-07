package com.interviewme.moderation.profanity.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Platform-global allowlist for terms that the ProfanityChecker would
 * otherwise reject. Admin-managed; no tenant_id (one list applies to all
 * tenants — same scope as LlmProviderConfig defaults).
 */
@Entity
@Table(name = "profanity_whitelist")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfanityWhitelist {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "term", nullable = false, unique = true, length = 64)
    private String term;

    @Column(name = "added_by_user_id", nullable = false)
    private Long addedByUserId;

    @Column(name = "added_at", nullable = false)
    private OffsetDateTime addedAt;

    @Column(name = "reason", length = 256)
    private String reason;

    @PrePersist
    protected void onCreate() {
        if (addedAt == null) addedAt = OffsetDateTime.now();
    }
}
