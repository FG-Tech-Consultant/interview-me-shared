package com.interviewme.repository;

import com.interviewme.model.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProfileRepository extends JpaRepository<Profile, Long> {

    Optional<Profile> findByUserIdAndDeletedAtIsNull(Long userId);

    boolean existsByUserIdAndDeletedAtIsNull(Long userId);

    Optional<Profile> findByIdAndDeletedAtIsNull(Long id);

    @Query("SELECT p FROM Profile p WHERE p.id = :id AND p.deletedAt IS NULL AND p.tenantId = :tenantId")
    Optional<Profile> findByIdAndTenantId(@Param("id") Long id, @Param("tenantId") Long tenantId);

    Optional<Profile> findByTenantId(Long tenantId);

    Optional<Profile> findBySlugAndDeletedAtIsNull(String slug);

    boolean existsBySlugAndDeletedAtIsNull(String slug);

    /**
     * Check slug existence globally (across all tenants) using native query
     * to bypass the Hibernate tenant filter. Slugs must be globally unique.
     */
    @Query(value = "SELECT EXISTS(SELECT 1 FROM profile WHERE slug = :slug AND deleted_at IS NULL)", nativeQuery = true)
    boolean existsBySlugGlobally(@Param("slug") String slug);

    /**
     * Spec 055 — tenant that owns a live slug, bypassing the Hibernate tenant
     * filter (a logged-in caller has TenantContext set, which would hide other
     * tenants' profiles and make "not found" indistinguishable from "not yours").
     */
    @Query(value = "SELECT tenant_id FROM profile WHERE slug = :slug AND deleted_at IS NULL", nativeQuery = true)
    Optional<Long> findTenantIdBySlugGlobally(@Param("slug") String slug);

    @Modifying
    @Query(value = "UPDATE profile SET view_count = view_count + 1 WHERE id = :profileId", nativeQuery = true)
    void incrementViewCount(@Param("profileId") Long profileId);

    @Query(value = "SELECT COALESCE(SUM(view_count), 0) FROM profile WHERE deleted_at IS NULL", nativeQuery = true)
    long sumAllViewCounts();

    /**
     * Cross-tenant searchable candidate pool for the public API
     * <code>candidates:search</code> endpoint. Native query intentionally
     * bypasses the Hibernate <code>tenantFilter</code> so a recruiter in
     * tenant A can discover a candidate in tenant B — provided the candidate
     * opted-in via <code>users.searchable_by_recruiters = true</code>.
     * That flag is the LGPD consent gate; do not relax it here.
     */
    @Query(value = "SELECT p.* FROM profile p " +
                   "JOIN users u ON u.id = p.user_id " +
                   "WHERE p.deleted_at IS NULL AND u.searchable_by_recruiters = true",
           countQuery = "SELECT COUNT(*) FROM profile p " +
                        "JOIN users u ON u.id = p.user_id " +
                        "WHERE p.deleted_at IS NULL AND u.searchable_by_recruiters = true",
           nativeQuery = true)
    Page<Profile> findSearchableCandidates(Pageable pageable);

    /**
     * Cross-tenant lookup of a single searchable candidate. Same consent gate
     * as {@link #findSearchableCandidates(Pageable)}.
     */
    @Query(value = "SELECT p.* FROM profile p " +
                   "JOIN users u ON u.id = p.user_id " +
                   "WHERE p.id = :id AND p.deleted_at IS NULL AND u.searchable_by_recruiters = true",
           nativeQuery = true)
    Optional<Profile> findSearchableCandidateById(@Param("id") Long id);

    /**
     * Filtered cross-tenant candidate search for the public API
     * <code>candidates:search</code> endpoint (ADR-007 EP-1). All filters are
     * AND-combined; null/empty filters are no-ops via the
     * <code>:param IS NULL</code> short-circuit. The skills filter requires a
     * non-empty list passed as a Postgres array — when no skills are
     * requested, callers MUST pass <code>:skillsEmpty = true</code> so the
     * subquery is bypassed (we cannot pass NULL to a JPA list parameter).
     *
     * Same LGPD consent gate as {@link #findSearchableCandidates}.
     */
    @Query(value = "SELECT p.* FROM profile p " +
                   "JOIN users u ON u.id = p.user_id " +
                   "WHERE p.deleted_at IS NULL " +
                   "AND u.searchable_by_recruiters = true " +
                   "AND (CAST(:role AS text) IS NULL OR LOWER(p.headline) LIKE LOWER(CONCAT('%', CAST(:role AS text), '%'))) " +
                   "AND (CAST(:seniority AS text) IS NULL OR LOWER(p.headline) LIKE LOWER(CONCAT('%', CAST(:seniority AS text), '%'))) " +
                   "AND (CAST(:location AS text) IS NULL OR LOWER(p.location) LIKE LOWER(CONCAT('%', CAST(:location AS text), '%'))) " +
                   "AND (:skillsEmpty = true OR EXISTS (" +
                   "    SELECT 1 FROM user_skill us " +
                   "    JOIN skill s ON s.id = us.skill_id " +
                   "    WHERE us.profile_id = p.id " +
                   "    AND us.deleted_at IS NULL " +
                   "    AND LOWER(s.name) IN (:skills)" +
                   "))",
           countQuery = "SELECT COUNT(*) FROM profile p " +
                        "JOIN users u ON u.id = p.user_id " +
                        "WHERE p.deleted_at IS NULL " +
                        "AND u.searchable_by_recruiters = true " +
                        "AND (CAST(:role AS text) IS NULL OR LOWER(p.headline) LIKE LOWER(CONCAT('%', CAST(:role AS text), '%'))) " +
                        "AND (CAST(:seniority AS text) IS NULL OR LOWER(p.headline) LIKE LOWER(CONCAT('%', CAST(:seniority AS text), '%'))) " +
                        "AND (CAST(:location AS text) IS NULL OR LOWER(p.location) LIKE LOWER(CONCAT('%', CAST(:location AS text), '%'))) " +
                        "AND (:skillsEmpty = true OR EXISTS (" +
                        "    SELECT 1 FROM user_skill us " +
                        "    JOIN skill s ON s.id = us.skill_id " +
                        "    WHERE us.profile_id = p.id " +
                        "    AND us.deleted_at IS NULL " +
                        "    AND LOWER(s.name) IN (:skills)" +
                        "))",
           nativeQuery = true)
    Page<Profile> findSearchableCandidatesFiltered(
            @Param("role") String role,
            @Param("seniority") String seniority,
            @Param("location") String location,
            @Param("skills") List<String> skills,
            @Param("skillsEmpty") boolean skillsEmpty,
            Pageable pageable);
}
