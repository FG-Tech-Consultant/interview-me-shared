package com.interviewme.geo.repository;

import com.interviewme.geo.model.GeoCountry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface GeoCountryRepository extends JpaRepository<GeoCountry, Long> {

    Optional<GeoCountry> findByIso2(String iso2);

    List<GeoCountry> findAllByOrderByNameAsc();

    @Query("SELECT c FROM GeoCountry c WHERE LOWER(c.name) LIKE LOWER(CONCAT(:q, '%')) ORDER BY c.name ASC")
    List<GeoCountry> findByNamePrefix(@Param("q") String q);
}
