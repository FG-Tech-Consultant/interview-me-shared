package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;

import java.time.OffsetDateTime;

/**
 * Wave 36 / job posting metrics — anonymous visit log for a public
 * job page. One row per (job_posting_id, session_token); duplicate
 * inserts inside the same browser session collapse to a single row
 * via the partial-unique index defined in
 * {@code 20260506232432-create-job-posting-visit.xml}.
 *
 * <p>LGPD: ip_address / user_agent are kept for abuse / dedupe but
 * the metrics endpoint never exposes them — the admin only ever sees
 * counts.
 */
@Entity
@Table(name = "job_posting_visit")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class JobPostingVisit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "job_posting_id", nullable = false)
    private Long jobPostingId;

    @Column(name = "session_token", nullable = false, length = 100)
    private String sessionToken;

    @Column(name = "ip_address", length = 50)
    private String ipAddress;

    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = OffsetDateTime.now();
    }
}
