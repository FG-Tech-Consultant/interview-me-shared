package com.interviewme.geo.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Wave 30 — global reference data, NOT tenant-scoped.
 * Sourced from GeoNames countryInfo.txt (CC BY 4.0).
 */
@Entity
@Table(name = "geo_country")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GeoCountry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 2, unique = true)
    private String iso2;

    @Column(length = 3)
    private String iso3;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 2)
    private String continent;

    @Column(name = "currency_code", length = 3)
    private String currencyCode;

    @Column(name = "phone_prefix", length = 8)
    private String phonePrefix;
}
