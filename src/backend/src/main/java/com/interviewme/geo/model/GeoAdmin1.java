package com.interviewme.geo.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Wave 30 — first-level administrative regions (states/provinces).
 * Sourced from GeoNames admin1CodesASCII.txt (CC BY 4.0).
 */
@Entity
@Table(name = "geo_admin1")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GeoAdmin1 {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "country_iso2", nullable = false, length = 2)
    private String countryIso2;

    @Column(nullable = false, length = 20)
    private String code;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "ascii_name", nullable = false, length = 200)
    private String asciiName;

    @Column(name = "geonames_id")
    private Long geonamesId;
}
