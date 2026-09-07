package com.interviewme.geo.service;

import com.interviewme.geo.dto.LocationAutocompleteResult;
import com.interviewme.geo.model.GeoAdmin1;
import com.interviewme.geo.model.GeoCity;
import com.interviewme.geo.model.GeoCountry;
import com.interviewme.geo.repository.GeoAdmin1Repository;
import com.interviewme.geo.repository.GeoCityRepository;
import com.interviewme.geo.repository.GeoCountryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Wave 30 — local-DB location autocomplete (replaces Photon/Nominatim
 * external geocoding entirely).
 *
 * <p>Population-weighted ranking via geo_city.population DESC. Falls
 * back to pg_trgm trigram fuzzy when prefix returns zero matches —
 * "Sao Pualo" → São Paulo.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LocationAutocompleteService {

    private final GeoCountryRepository countryRepository;
    private final GeoAdmin1Repository admin1Repository;
    private final GeoCityRepository cityRepository;

    @Transactional(readOnly = true)
    public List<LocationAutocompleteResult> searchCities(String q, String country, int limit) {
        if (q == null || q.trim().length() < 2) return List.of();
        String normalized = q.trim();
        int safeLimit = Math.min(Math.max(limit, 1), 25);
        String safeCountry = (country == null || country.isBlank()) ? null : country.toUpperCase();

        List<GeoCity> rows = cityRepository.findByAsciiNamePrefix(normalized, safeCountry, safeLimit);
        if (rows.isEmpty()) {
            rows = cityRepository.findByAsciiNameTrigram(normalized, safeCountry, safeLimit);
        }

        Map<String, GeoCountry> countryCache = new HashMap<>();
        Map<String, GeoAdmin1> admin1Cache = new HashMap<>();

        return rows.stream().map(c -> toCityResult(c, countryCache, admin1Cache)).toList();
    }

    @Transactional(readOnly = true)
    public List<LocationAutocompleteResult> searchAdmin1(String q, String country, int limit) {
        if (q == null || q.trim().length() < 2) return List.of();
        String safeCountry = (country == null || country.isBlank()) ? null : country.toUpperCase();
        List<GeoAdmin1> rows = admin1Repository.findByAsciiNamePrefix(q.trim(), safeCountry);
        return rows.stream().limit(Math.min(limit, 25))
            .map(a -> toAdmin1Result(a))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<LocationAutocompleteResult> searchCountries(String q, int limit) {
        if (q == null || q.trim().length() < 2) return List.of();
        return countryRepository.findByNamePrefix(q.trim()).stream()
            .limit(Math.min(limit, 25))
            .map(this::toCountryResult)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<GeoCountry> listCountries() {
        return countryRepository.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public List<GeoAdmin1> listAdmin1ByCountry(String iso2) {
        if (iso2 == null || iso2.isBlank()) return List.of();
        return admin1Repository.findByCountryIso2OrderByNameAsc(iso2.toUpperCase());
    }

    private LocationAutocompleteResult toCityResult(GeoCity c,
                                                    Map<String, GeoCountry> countryCache,
                                                    Map<String, GeoAdmin1> admin1Cache) {
        GeoCountry country = countryCache.computeIfAbsent(c.getCountryIso2(),
            iso -> countryRepository.findByIso2(iso).orElse(null));
        String admin1Key = c.getCountryIso2() + "." + (c.getAdmin1Code() == null ? "" : c.getAdmin1Code());
        GeoAdmin1 admin1 = admin1Cache.computeIfAbsent(admin1Key,
            k -> (c.getAdmin1Code() == null || c.getAdmin1Code().isBlank())
                ? null
                : admin1Repository.findByCountryIso2AndCode(c.getCountryIso2(), c.getAdmin1Code()).orElse(null));
        String countryName = country != null ? country.getName() : c.getCountryIso2();
        String admin1Name = admin1 != null ? admin1.getName() : null;

        StringBuilder label = new StringBuilder(c.getName());
        if (admin1Name != null) label.append(", ").append(admin1Name);
        if (countryName != null) label.append(", ").append(countryName);

        return new LocationAutocompleteResult(
            "city",
            c.getGeonamesId(),
            c.getName(),
            c.getAsciiName(),
            c.getAdmin1Code(),
            admin1Name,
            c.getCountryIso2(),
            countryName,
            c.getPopulation(),
            c.getLatitude(),
            c.getLongitude(),
            label.toString()
        );
    }

    private LocationAutocompleteResult toAdmin1Result(GeoAdmin1 a) {
        Optional<GeoCountry> country = countryRepository.findByIso2(a.getCountryIso2());
        String countryName = country.map(GeoCountry::getName).orElse(a.getCountryIso2());
        return new LocationAutocompleteResult(
            "admin1",
            a.getGeonamesId(),
            a.getName(),
            a.getAsciiName(),
            a.getCode(),
            a.getName(),
            a.getCountryIso2(),
            countryName,
            null,
            null,
            null,
            a.getName() + ", " + countryName
        );
    }

    private LocationAutocompleteResult toCountryResult(GeoCountry c) {
        return new LocationAutocompleteResult(
            "country",
            null,
            c.getName(),
            c.getName(),
            null,
            null,
            c.getIso2(),
            c.getName(),
            null,
            null,
            null,
            c.getName()
        );
    }
}
