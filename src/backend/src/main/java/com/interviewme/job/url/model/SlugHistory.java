package com.interviewme.job.url.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Wave 30 — alias row inserted when a JobPosting slug is renamed.
 * Public URL hits to old_slug 301 to canonical until redirected_until.
 * Daily @Scheduled purge in SlugHistoryService removes expired aliases.
 */
@Entity
@Table(name = "slug_history")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlugHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_posting_id", nullable = false)
    private Long jobPostingId;

    @Column(name = "old_slug", nullable = false, length = 120)
    private String oldSlug;

    @Column(name = "redirected_until", nullable = false)
    private OffsetDateTime redirectedUntil;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = OffsetDateTime.now();
    }
}
