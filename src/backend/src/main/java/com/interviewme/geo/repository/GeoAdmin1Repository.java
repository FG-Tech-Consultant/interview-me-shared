package com.interviewme.geo.repository;

import com.interviewme.geo.model.GeoAdmin1;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface GeoAdmin1Repository extends JpaRepository<GeoAdmin1, Long> {

    List<GeoAdmin1> findByCountryIso2OrderByNameAsc(String countryIso2);

    Optional<GeoAdmin1> findByCountryIso2AndCode(String countryIso2, String code);

    @Query("SELECT a FROM GeoAdmin1 a WHERE LOWER(a.asciiName) LIKE LOWER(CONCAT(:q, '%')) " +
           "AND (:country IS NULL OR a.countryIso2 = :country) ORDER BY a.name ASC")
    List<GeoAdmin1> findByAsciiNamePrefix(@Param("q") String q, @Param("country") String country);
}
