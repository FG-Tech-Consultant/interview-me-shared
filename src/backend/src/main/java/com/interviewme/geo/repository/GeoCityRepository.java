package com.interviewme.geo.repository;

import com.interviewme.geo.model.GeoCity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface GeoCityRepository extends JpaRepository<GeoCity, Long> {

    Optional<GeoCity> findByGeonamesId(Long geonamesId);

    /**
     * Prefix match on lowercased ascii_name + optional country filter,
     * ordered by population DESC. Hits idx_geo_city_ascii_name_lower
     * (BTREE on LOWER(ascii_name) text_pattern_ops) for prefix scan +
     * idx_geo_city_population for sort.
     */
    @Query(value = "SELECT * FROM geo_city " +
                   "WHERE LOWER(ascii_name) LIKE LOWER(:q) || '%' " +
                   "AND (:country IS NULL OR country_iso2 = :country) " +
                   "ORDER BY population DESC " +
                   "LIMIT :lim",
           nativeQuery = true)
    List<GeoCity> findByAsciiNamePrefix(@Param("q") String q,
                                        @Param("country") String country,
                                        @Param("lim") int lim);

    /**
     * Trigram fuzzy fallback when prefix returns 0 rows. Hits
     * idx_geo_city_ascii_name_trgm (GIN gin_trgm_ops). Threshold 0.3
     * matches Postgres pg_trgm default; tighten if results too noisy.
     */
    @Query(value = "SELECT * FROM geo_city " +
                   "WHERE ascii_name % :q " +
                   "AND (:country IS NULL OR country_iso2 = :country) " +
                   "ORDER BY similarity(ascii_name, :q) DESC, population DESC " +
                   "LIMIT :lim",
           nativeQuery = true)
    List<GeoCity> findByAsciiNameTrigram(@Param("q") String q,
                                         @Param("country") String country,
                                         @Param("lim") int lim);
}
