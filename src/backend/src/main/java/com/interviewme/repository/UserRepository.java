package com.interviewme.repository;

import com.interviewme.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);
    List<User> findByTenantId(Long tenantId);

    // Wave 26 (spec 018): Google OAuth2 sign-in resolution path.
    Optional<User> findByGoogleSubjectId(String googleSubjectId);

    // Spec 041 — account claim: looked up on the permitAll chain (TenantContext
    // null → tenant filter not applied → global), so the raw claim token from
    // any partner-provisioned account resolves regardless of tenant.
    Optional<User> findByClaimTokenHash(String claimTokenHash);

    // 2026-05-06 PM feedback #5: CPF uniqueness pre-check (digits-only).
    // The DB-level partial unique index is the source of truth; this is a
    // service-side fast path that maps the duplicate to a friendly i18n
    // key (errors.cpfAlreadyRegistered) before the constraint violation.
    //
    // NOTE: this method is JPA-managed and therefore subject to the
    // {@code tenantFilter} Hibernate filter enabled by
    // {@code TenantFilterAspect}. For unauthenticated paths (e.g.
    // {@code AuthService.register}) the filter is inactive, so this works
    // fine. For authenticated paths (e.g. {@code AuthService.completeProfile})
    // use {@link #existsByCpfAcrossTenants(String)} which bypasses the
    // filter via a native query — otherwise the cross-tenant duplicate
    // check returns empty and the DB unique index throws a
    // {@code DataIntegrityViolationException} at flush time (HTTP 500
    // instead of the intended 409).
    Optional<User> findByCpf(String cpf);

    /**
     * 2026-05-06 hotfix — global CPF existence check that bypasses the
     * Hibernate tenantFilter (native query — see {@code TenantFilterAspect}).
     * Required by {@link com.interviewme.service.AuthService#completeProfile}
     * which runs under an authenticated principal; the regular
     * {@link #findByCpf(String)} is tenant-scoped and therefore misses
     * duplicates on other tenants, allowing the request to reach the DB
     * partial unique index ({@code idx_users_cpf}) and return a 500.
     */
    @Query(value = "SELECT EXISTS(SELECT 1 FROM users WHERE cpf = :cpf)", nativeQuery = true)
    boolean existsByCpfAcrossTenants(@Param("cpf") String cpf);

    @Query(value = "SELECT * FROM users WHERE email LIKE :pattern", nativeQuery = true)
    List<User> findByEmailLike(@Param("pattern") String pattern);
}
