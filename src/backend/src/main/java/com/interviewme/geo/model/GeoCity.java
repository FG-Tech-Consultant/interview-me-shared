package com.interviewme.geo.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Wave 30 — populated places, population ≥ 15,000.
 * Sourced from GeoNames cities15000.zip (CC BY 4.0).
 */
@Entity
@Table(name = "geo_city")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GeoCity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "geonames_id", nullable = false, unique = true)
    private Long geonamesId;

    @Column(name = "country_iso2", nullable = false, length = 2)
    private String countryIso2;

    @Column(name = "admin1_code", length = 20)
    private String admin1Code;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "ascii_name", nullable = false, length = 200)
    private String asciiName;

    @Column(nullable = false)
    private Long population = 0L;

    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;
}
