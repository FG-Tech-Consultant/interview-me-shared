package com.interviewme.model;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Type;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

@Entity
@Table(name = "job_posting")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class JobPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "company_id")
    private Long companyId;

    @Column(nullable = false, length = 255)
    private String title;

    /**
     * Wave 30 — `unique=true` is left as a Hibernate DDL hint only; the
     * actual constraint is the partial unique index
     * uq_job_posting_company_slug_active(company_id, slug) WHERE deleted_at
     * IS NULL, created in 20260506050203-job-posting-slug-per-company-unique.xml.
     * We run with ddl-auto=validate in non-test environments so this hint
     * never reaches production.
     */
    @Column(nullable = false, length = 100, unique = true)
    private String slug;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(columnDefinition = "TEXT")
    private String requirements;

    @Column(columnDefinition = "TEXT")
    private String benefits;

    @Column(length = 255)
    private String location;

    // Wave 30 — structured location fields populated when user picks an
    // autocomplete suggestion. Free-text `location` preserved for backward
    // compat with rows seeded before Wave 30.
    @Column(name = "country_iso2", length = 2)
    private String countryIso2;

    @Column(name = "admin1_code", length = 20)
    private String admin1Code;

    @Column(name = "city_geonames_id")
    private Long cityGeonamesId;

    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;

    @Column(name = "work_model", length = 50)
    private String workModel;

    @Column(name = "salary_range", length = 100)
    private String salaryRange;

    @Column(name = "experience_level", length = 50)
    private String experienceLevel;

    // Wave 31 — Job creation wizard + structured salary fields. All
    // nullable except salary_publish. seed_context column is shipped
    // but UI does not populate in v1 (privacy + storage cost; reserved
    // for v2 "Regenerate from seed").
    @Column(name = "seed_context", columnDefinition = "TEXT")
    private String seedContext;

    @Column(name = "role_family", length = 32)
    private String roleFamily;

    @Column(name = "seniority", length = 16)
    private String seniority;

    @Column(name = "salary_currency", length = 3)
    private String salaryCurrency;

    @Column(name = "salary_min")
    private Integer salaryMin;

    @Column(name = "salary_max")
    private Integer salaryMax;

    @Column(name = "salary_publish", nullable = false)
    private Boolean salaryPublish = Boolean.TRUE;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private JobPostingStatus status = JobPostingStatus.ACTIVE;

    @Type(JsonBinaryType.class)
    @Column(name = "required_skills", columnDefinition = "jsonb")
    private List<String> requiredSkills;

    @Type(JsonBinaryType.class)
    @Column(name = "nice_to_have_skills", columnDefinition = "jsonb")
    private List<String> niceToHaveSkills;

    /**
     * Wave 33 / Spec 030 — optional FK to {@code hiring_manager(id)}.
     * Nullable; existing jobs continue to work with no HM linked. ON DELETE
     * SET NULL at the DB level so an admin deleting a HM doesn't orphan the
     * job posting; service-layer also bulk-clears the FK on soft delete.
     */
    @Column(name = "hiring_manager_id")
    private Long hiringManagerId;

    // ── Spec 029 (Reverse Fit Score / C4) — additive nullable transparency
    // fields. All nullable; legacy rows read back null. Score is
    // computed-on-read (no persisted score column). See migration
    // 20260506083103-job-posting-add-reverse-fit-fields.xml.

    // Compensation (extends Wave 31 salary triple).
    @Column(name = "equity_pct_min", precision = 5, scale = 2)
    private BigDecimal equityPctMin;

    @Column(name = "equity_pct_max", precision = 5, scale = 2)
    private BigDecimal equityPctMax;

    @Column(name = "signing_bonus_disclosed")
    private Boolean signingBonusDisclosed;

    @Column(name = "signing_bonus_amount")
    private Integer signingBonusAmount;

    // Work regime.
    @Column(name = "work_regime", length = 16)
    private String workRegime;

    @Column(name = "timezone_overlap_hours")
    private Short timezoneOverlapHours;

    @Column(name = "travel_percent")
    private Short travelPercent;

    // Culture markers.
    @Column(name = "team_size")
    private Integer teamSize;

    @Column(name = "async_sync", length = 16)
    private String asyncSync;

    @Column(name = "oncall_expectation", length = 20)
    private String oncallExpectation;

    @Column(name = "eng_pm_ratio", length = 10)
    private String engPmRatio;

    @Column(name = "eng_product_ratio", length = 10)
    private String engProductRatio;

    // Tech stack honesty (informational secondary stack does NOT score).
    @Type(JsonBinaryType.class)
    @Column(name = "primary_stack", columnDefinition = "jsonb")
    private List<String> primaryStack;

    @Type(JsonBinaryType.class)
    @Column(name = "secondary_stack", columnDefinition = "jsonb")
    private List<String> secondaryStack;

    // Process honesty.
    @Column(name = "interview_stages_count")
    private Short interviewStagesCount;

    @Column(name = "interview_total_hours_estimate", precision = 4, scale = 1)
    private BigDecimal interviewTotalHoursEstimate;

    @Column(name = "takehome")
    private Boolean takehome;

    @Column(name = "takehome_hours")
    private Short takehomeHours;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = OffsetDateTime.now();
        updatedAt = OffsetDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
