package com.interviewme.job.url.repository;

import com.interviewme.job.url.model.SlugHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;

@Repository
public interface SlugHistoryRepository extends JpaRepository<SlugHistory, Long> {

    @Query("SELECT h FROM SlugHistory h " +
           "WHERE h.oldSlug = :slug AND h.redirectedUntil > :now " +
           "ORDER BY h.createdAt DESC")
    Optional<SlugHistory> findActiveAlias(@Param("slug") String slug, @Param("now") OffsetDateTime now);

    @Modifying
    @Query("DELETE FROM SlugHistory h WHERE h.redirectedUntil <= :now")
    int deleteExpired(@Param("now") OffsetDateTime now);
}
