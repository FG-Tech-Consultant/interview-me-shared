package com.interviewme.geo.dto;

import java.math.BigDecimal;

/**
 * Wave 30 — single autocomplete suggestion. Population intentionally
 * NOT exposed in the displayLabel per spec §7 Q5 lean ("don't show
 * population in the dropdown"). Caller receives it for its own
 * ranking/debugging if needed but the UI doesn't render it.
 */
public record LocationAutocompleteResult(
    String type,
    Long geonamesId,
    String name,
    String asciiName,
    String admin1Code,
    String admin1Name,
    String countryIso2,
    String countryName,
    Long population,
    BigDecimal latitude,
    BigDecimal longitude,
    String displayLabel
) {}
