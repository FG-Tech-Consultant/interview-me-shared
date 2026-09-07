package com.interviewme.service;

import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.hiringmanager.HiringManagerCreateRequest;
import com.interviewme.dto.hiringmanager.HiringManagerResponse;
import com.interviewme.dto.hiringmanager.HiringManagerUpdateRequest;
import com.interviewme.model.Company;
import com.interviewme.model.HiringManager;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.HiringManagerRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Wave 33 / Spec 030 — Hiring Manager admin CRUD service.
 *
 * <p>Multi-tenant defense in depth (im-implementer hard rule #1):
 * <ul>
 *   <li>Controller has {@code @PreAuthorize("hasRole('COMPANY_ADMIN')")}.</li>
 *   <li>Service explicitly checks {@code entity.tenantId == currentTenantId}
 *       on every protected operation. Cross-tenant reads return 404 (not
 *       403 — don't leak existence) per spec ERROR-5.</li>
 * </ul>
 *
 * <p>Slug auto-generation runs on create when the request omits {@code slug};
 * the generator slugifies {@code name} and falls back to a UUID suffix on
 * collision (matching {@link JobPostingService#generateSlug(String, Long)}).
 *
 * <p>Soft delete: sets {@code deletedAt = now()} AND bulk-clears the FK on
 * every JobPosting in the same tenant pointing to this HM (so the public
 * job page hides the orphaned card immediately, not on next edit).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HiringManagerService {

    private final HiringManagerRepository hiringManagerRepository;
    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final HiringManagerSanitizer sanitizer;

    @Transactional
    public HiringManagerResponse create(HiringManagerCreateRequest req) {
        Long tenantId = requireTenant();

        // Resolve companyId — caller may omit (1:1 tenant→company in v1).
        final Long requestedCompanyId = req.companyId();
        Company company;
        Long companyId;
        if (requestedCompanyId == null) {
            company = companyRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                    "No company found for tenant " + tenantId));
            companyId = company.getId();
        } else {
            company = companyRepository.findByIdAndTenantId(requestedCompanyId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                    "Company not found in tenant: " + requestedCompanyId));
            companyId = requestedCompanyId;
        }

        // Sanitize bio + URLs server-side (defense in depth).
        String bio = sanitizer.sanitizeBio(req.bioMd());
        sanitizer.validateHttpsOrThrow(req.photoUrl(), "photoUrl");
        sanitizer.validateLinks(req.links());

        String slug = (req.slug() == null || req.slug().isBlank())
            ? generateUniqueSlug(req.name(), tenantId)
            : req.slug();

        if (hiringManagerRepository.existsByTenantIdAndSlugAndDeletedAtIsNull(tenantId, slug)) {
            throw new SlugAlreadyInUseException(slug);
        }

        HiringManager hm = new HiringManager();
        hm.setTenantId(tenantId);
        hm.setCompanyId(companyId);
        hm.setName(req.name().trim());
        hm.setSlug(slug);
        hm.setPhotoUrl(blankToNull(req.photoUrl()));
        hm.setBioMd(bio);
        hm.setRole(blankToNull(req.role()));
        hm.setYearsInCompany(req.yearsInCompany());
        hm.setTechStack(req.techStack());
        hm.setLinks(req.links());
        // Privacy default: false unless explicitly opted in.
        hm.setAcceptsDirectMessages(
            Boolean.TRUE.equals(req.acceptsDirectMessages()));

        hm = hiringManagerRepository.save(hm);
        log.info("Created HiringManager id={} slug={} tenantId={} companyId={}",
            hm.getId(), slug, tenantId, companyId);
        return toResponse(hm);
    }

    @Transactional(readOnly = true)
    public List<HiringManagerResponse> findAll() {
        requireTenant();
        return hiringManagerRepository.findByDeletedAtIsNullOrderByNameAsc()
            .stream().map(HiringManagerService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public HiringManagerResponse findById(Long id) {
        Long tenantId = requireTenant();
        HiringManager hm = loadOwnedOrThrow(id, tenantId);
        return toResponse(hm);
    }

    @Transactional
    public HiringManagerResponse update(Long id, HiringManagerUpdateRequest req) {
        Long tenantId = requireTenant();
        HiringManager hm = loadOwnedOrThrow(id, tenantId);

        if (req.bioMd() != null) {
            hm.setBioMd(sanitizer.sanitizeBio(req.bioMd()));
        }
        if (req.photoUrl() != null) {
            sanitizer.validateHttpsOrThrow(req.photoUrl(), "photoUrl");
            hm.setPhotoUrl(blankToNull(req.photoUrl()));
        }
        if (req.links() != null) {
            sanitizer.validateLinks(req.links());
            hm.setLinks(req.links());
        }
        if (req.name() != null) hm.setName(req.name().trim());
        if (req.role() != null) hm.setRole(blankToNull(req.role()));
        if (req.yearsInCompany() != null) hm.setYearsInCompany(req.yearsInCompany());
        if (req.techStack() != null) hm.setTechStack(req.techStack());
        if (req.acceptsDirectMessages() != null) {
            hm.setAcceptsDirectMessages(req.acceptsDirectMessages());
        }
        if (req.slug() != null && !req.slug().equals(hm.getSlug())) {
            if (hiringManagerRepository
                    .existsByTenantIdAndSlugAndDeletedAtIsNullAndIdNot(tenantId, req.slug(), id)) {
                throw new SlugAlreadyInUseException(req.slug());
            }
            hm.setSlug(req.slug());
        }

        hm = hiringManagerRepository.save(hm);
        log.info("Updated HiringManager id={} tenantId={}", id, tenantId);
        return toResponse(hm);
    }

    @Transactional
    public void delete(Long id) {
        Long tenantId = requireTenant();
        HiringManager hm = loadOwnedOrThrow(id, tenantId);

        hm.setDeletedAt(OffsetDateTime.now());
        hiringManagerRepository.save(hm);

        // Bulk-clear FK on linked jobs in the same tenant so the public job
        // page hides the orphaned card immediately. Tenant-scoped query —
        // structural guarantee against cross-tenant mutation.
        int cleared = jobPostingRepository.clearHiringManagerForTenant(id, tenantId);
        log.info("Soft-deleted HiringManager id={} tenantId={} clearedJobs={}",
            id, tenantId, cleared);
    }

    /**
     * Loads a HM by id ensuring it belongs to {@code tenantId} and is
     * not soft-deleted. Cross-tenant or missing → 404 (no leak).
     */
    private HiringManager loadOwnedOrThrow(Long id, Long tenantId) {
        HiringManager hm = hiringManagerRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new EntityNotFoundException("Hiring manager not found: " + id));
        if (!tenantId.equals(hm.getTenantId())) {
            // Defense in depth: the JPA tenantFilter should already have
            // hidden it. Throwing 404 here is the explicit guard.
            throw new EntityNotFoundException("Hiring manager not found: " + id);
        }
        return hm;
    }

    private Long requireTenant() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new AccessDeniedException("No tenant on request thread");
        }
        return tenantId;
    }

    private String generateUniqueSlug(String name, Long tenantId) {
        String base = sanitizer.slugify(name);
        if (base.isBlank()) base = "hm";
        String slug = base;
        int attempt = 0;
        while (hiringManagerRepository.existsByTenantIdAndSlugAndDeletedAtIsNull(tenantId, slug)) {
            attempt++;
            slug = base + "-" + UUID.randomUUID().toString().substring(0, 6);
            if (attempt > 10) break;
        }
        return slug;
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    public static HiringManagerResponse toResponse(HiringManager hm) {
        return new HiringManagerResponse(
            hm.getId(),
            hm.getName(),
            hm.getSlug(),
            hm.getPhotoUrl(),
            hm.getBioMd(),
            hm.getRole(),
            hm.getYearsInCompany(),
            hm.getTechStack(),
            hm.getLinks(),
            Boolean.TRUE.equals(hm.getAcceptsDirectMessages()),
            hm.getCompanyId(),
            hm.getCreatedAt(),
            hm.getUpdatedAt()
        );
    }

    /** Slug already taken in tenant — controller maps to 409. */
    public static class SlugAlreadyInUseException extends RuntimeException {
        private final String slug;
        public SlugAlreadyInUseException(String slug) {
            super("Slug already in use: " + slug);
            this.slug = slug;
        }
        public String getSlug() { return slug; }
    }
}
