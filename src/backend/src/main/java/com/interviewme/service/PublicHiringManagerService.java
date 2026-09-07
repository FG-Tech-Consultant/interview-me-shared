package com.interviewme.service;

import com.interviewme.dto.hiringmanager.PublicHiringManagerResponse;
import com.interviewme.dto.hiringmanager.PublicHiringManagerResponse.CompanyPreview;
import com.interviewme.dto.hiringmanager.PublicHiringManagerResponse.OpenJobPreview;
import com.interviewme.model.Company;
import com.interviewme.model.HiringManager;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.HiringManagerRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Wave 33 / Spec 030 — Public hiring-manager profile lookup.
 *
 * <p>Resolves {@code companySlug} → tenant via {@link CompanyRepository},
 * then loads the HM by explicit {@code (tenantId, slug)} — bypassing the
 * Hibernate {@code tenantFilter} (no auth on public route, so no
 * TenantContext attached).
 *
 * <p>Cross-tenant slug attempts return 404 (not 403) per spec ERROR-5 —
 * we don't leak existence across tenants.
 *
 * <p>Privacy: response strips {@code tenantId}, {@code userId}, audit
 * timestamps, and any internal IDs. Open-jobs list is filtered to
 * {@code ACTIVE AND deleted_at IS NULL}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PublicHiringManagerService {

    private final CompanyRepository companyRepository;
    private final HiringManagerRepository hiringManagerRepository;
    private final JobPostingRepository jobPostingRepository;

    @Transactional(readOnly = true)
    public PublicHiringManagerResponse getBySlugs(String companySlug, String hmSlug) {
        Company company = companyRepository.findBySlugAndActiveTrue(companySlug)
            .orElseThrow(() -> new EntityNotFoundException(
                "Company not found: " + companySlug));

        HiringManager hm = hiringManagerRepository
            .findByTenantIdAndSlugAndDeletedAtIsNull(company.getTenantId(), hmSlug)
            .orElseThrow(() -> new EntityNotFoundException(
                "Hiring manager not found: " + hmSlug));

        // Belt-and-suspenders cross-tenant guard — same 404 as miss.
        if (!company.getTenantId().equals(hm.getTenantId())) {
            throw new EntityNotFoundException("Hiring manager not found: " + hmSlug);
        }

        List<JobPosting> jobs = jobPostingRepository
            .findByHiringManagerIdAndTenantIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(
                hm.getId(), hm.getTenantId(), JobPostingStatus.ACTIVE);

        List<OpenJobPreview> openJobs = jobs.stream()
            .map(j -> new OpenJobPreview(
                j.getSlug(),
                companySlug,
                j.getTitle(),
                j.getLocation(),
                j.getWorkModel()))
            .toList();

        CompanyPreview companyPreview = new CompanyPreview(
            company.getSlug(),
            company.getName(),
            company.getLogoUrl(),
            company.getBrandColor()
        );

        return new PublicHiringManagerResponse(
            hm.getName(),
            hm.getSlug(),
            hm.getPhotoUrl(),
            hm.getBioMd(),
            hm.getRole(),
            hm.getYearsInCompany(),
            hm.getTechStack(),
            hm.getLinks(),
            Boolean.TRUE.equals(hm.getAcceptsDirectMessages()),
            companyPreview,
            openJobs
        );
    }
}
