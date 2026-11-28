package com.interviewme.model;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Type;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "profile")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Profile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Column(name = "full_name", nullable = false, length = 255)
    private String fullName;

    @Column(name = "headline", length = 255)
    private String headline;

    @Column(name = "agent_name", length = 30)
    private String agentName;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;

    /**
     * Spec 051 — the candidate's answer to "who are you outside LinkedIn?".
     *
     * <p>PRIVATE BY DESIGN. Never rendered on the public profile page and never
     * returned by {@code PublicProfileResponse} or the partner-facing public API —
     * it exists only as retrieval context for the candidate's own AI agent, and only
     * surfaces when a visitor asks about life outside work. A summary is a pitch the
     * candidate writes to be read; this is context they write to be understood, and
     * conflating the two would turn it into another optimized shop window.
     */
    @Column(name = "beyond_work", columnDefinition = "TEXT")
    private String beyondWork;

    @Column(name = "location", length = 255)
    private String location;

    // Wave 30 — structured location fields (free-text preserved above)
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

    @Type(JsonBinaryType.class)
    @Column(name = "languages", columnDefinition = "jsonb")
    private List<String> languages;

    @Type(JsonBinaryType.class)
    @Column(name = "professional_links", columnDefinition = "jsonb")
    private Map<String, String> professionalLinks;

    @Type(JsonBinaryType.class)
    @Column(name = "career_preferences", columnDefinition = "jsonb")
    private Map<String, Object> careerPreferences;

    @Column(name = "slug", length = 50, unique = true)
    private String slug;

    @Column(name = "slug_change_count", nullable = false)
    private Integer slugChangeCount = 0;

    @Column(name = "view_count", nullable = false)
    private Long viewCount = 0L;

    @Column(name = "default_visibility", nullable = false, length = 20)
    private String defaultVisibility = "private";

    /**
     * PM Gap B — the owner's language preference ({@code en | pt-BR | es}), read first by the
     * {@code LocaleResolverService} chain for owner-facing output (emails to the owner, AI text
     * the owner generates).
     *
     * <p>Spec 061 follow-up (1.100.1): {@code null} means "unknown" and the resolver falls
     * through to {@code Accept-Language}. Written when the profile is created (UI language of
     * the create request / partner provisioning hint), on account claim, and whenever the
     * signed-in owner switches UI language ({@code PUT /api/profiles/me/locale}). It used to
     * default to {@code 'en'} and was never written, which pinned every signed-in user to English.
     */
    @Column(name = "locale", length = 10)
    private String locale;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    @OneToMany(mappedBy = "profile", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<JobExperience> jobExperiences;

    @OneToMany(mappedBy = "profile", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Education> education;

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
