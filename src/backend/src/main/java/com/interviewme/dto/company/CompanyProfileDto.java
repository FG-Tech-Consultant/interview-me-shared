package com.interviewme.dto.company;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record CompanyProfileDto(
    Long id,
    String name,
    String cnpj,
    String website,
    String sector,
    String size,
    String description,
    String logoUrl,
    String country,
    String city,
    List<String> countries,
    Boolean active,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    String brandColor,
    String heroImageUrl,
    String tagline,
    String agentName,

    // Wave 30 — slug exposed (so the UI can render canonical URL preview)
    // + freeze flag derived from "any PUBLIC job exists" check.
    String slug,
    Boolean slugFrozen,

    // Wave 30 — structured HQ location.
    String countryIso2,
    String admin1Code,
    Long cityGeonamesId,
    BigDecimal latitude,
    BigDecimal longitude
) {
    /** Pre-Wave-30 18-arg compat. */
    public CompanyProfileDto(
        Long id, String name, String cnpj, String website, String sector, String size,
        String description, String logoUrl, String country, String city, List<String> countries,
        Boolean active, OffsetDateTime createdAt, OffsetDateTime updatedAt,
        String brandColor, String heroImageUrl, String tagline, String agentName
    ) {
        this(id, name, cnpj, website, sector, size, description, logoUrl, country, city,
             countries, active, createdAt, updatedAt, brandColor, heroImageUrl, tagline,
             agentName, null, null, null, null, null, null, null);
    }
}
