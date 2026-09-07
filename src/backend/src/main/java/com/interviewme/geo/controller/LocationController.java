package com.interviewme.geo.controller;

import com.interviewme.geo.dto.LocationAutocompleteResult;
import com.interviewme.geo.model.GeoAdmin1;
import com.interviewme.geo.model.GeoCountry;
import com.interviewme.geo.service.LocationAutocompleteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Wave 30 — public location autocomplete API.
 *
 * <p>Open endpoint (no auth) — geographic data is reference data with
 * no tenant scope. Rate limit handled at gateway. Cache headers tell
 * the browser to cache for 1 hour to keep keystroke-driven autocomplete
 * cheap.
 */
@RestController
@RequestMapping("/api/v1/locations")
@RequiredArgsConstructor
@Slf4j
public class LocationController {

    private final LocationAutocompleteService service;

    @GetMapping("/autocomplete")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, List<LocationAutocompleteResult>>> autocomplete(
            @RequestParam(name = "q") String q,
            @RequestParam(name = "type", defaultValue = "city") String type,
            @RequestParam(name = "country", required = false) String country,
            @RequestParam(name = "lang", required = false) String lang,
            @RequestParam(name = "limit", defaultValue = "10") int limit) {
        List<LocationAutocompleteResult> results = switch (type.toLowerCase()) {
            case "admin1" -> service.searchAdmin1(q, country, limit);
            case "country" -> service.searchCountries(q, limit);
            default -> service.searchCities(q, country, limit);
        };
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
            .body(Map.of("results", results));
    }

    @GetMapping("/countries")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, List<GeoCountry>>> countries() {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePublic())
            .body(Map.of("results", service.listCountries()));
    }

    @GetMapping("/admin1")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, List<GeoAdmin1>>> admin1(@RequestParam("country") String country) {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePublic())
            .body(Map.of("results", service.listAdmin1ByCountry(country)));
    }
}
