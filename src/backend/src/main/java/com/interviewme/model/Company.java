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
@Table(name = "company")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 80, unique = true)
    private String slug;

    @Column(length = 20, unique = true)
    private String cnpj;

    @Column(length = 500)
    private String website;

    @Column(length = 100)
    private String sector;

    @Column(length = 20)
    private String size;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    @Column(length = 100)
    private String country;

    @Column(length = 100)
    private String city;

    /**
     * PM Gap B — optional tenant-level fallback locale for AI-generated text
     * output, used when the requesting user has no profile (or its locale is
     * blank). Null means "no preference" — the resolver falls through to 'en'.
     */
    @Column(name = "locale", length = 10)
    private String locale;

    // Wave 30 — structured HQ location (free-text country/city preserved above)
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
    @Column(name = "countries", columnDefinition = "jsonb")
    private List<String> countries;

    @Column(name = "brand_color", length = 7)
    private String brandColor;

    @Column(name = "hero_image_url", length = 512)
    private String heroImageUrl;

    @Column(name = "tagline", length = 80)
    private String tagline;

    @Column(name = "agent_name", length = 30)
    private String agentName;

    @Column(nullable = false)
    private Boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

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
