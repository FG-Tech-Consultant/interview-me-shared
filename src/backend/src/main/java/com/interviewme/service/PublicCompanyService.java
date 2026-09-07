package com.interviewme.service;

import com.interviewme.dto.publiccompany.PublicCompanyResponse;
import com.interviewme.model.Company;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Resolves a public-facing company snapshot by slug. Mirrors the
 * {@code /p/:slug} candidate page on the company side: any visitor can
 * see the company hero (name, sector, footprint) plus the active jobs
 * the company is hiring for, without authenticating.
 *
 * <p>The company.slug field is the LGPD/visibility gate equivalent of
 * profile.slug: a company exists publicly only after a slug is set.
 * The Sigma seed pre-populates one for the demo flow.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PublicCompanyService {

    private final CompanyRepository companyRepository;
    private final JobPostingRepository jobPostingRepository;

    @Transactional(readOnly = true)
    public PublicCompanyResponse getBySlug(String slug) {
        Company company = companyRepository.findBySlugAndActiveTrue(slug)
            .orElseThrow(() -> new EntityNotFoundException(
                "No active public company for slug=" + slug));

        var activeJobs = jobPostingRepository
            .findByCompanyIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(
                company.getId(), JobPostingStatus.ACTIVE)
            .stream()
            .map(JobPostingService::toDto)
            .toList();

        return new PublicCompanyResponse(
            company.getSlug(),
            company.getName(),
            company.getWebsite(),
            company.getSector(),
            company.getSize(),
            company.getDescription(),
            company.getLogoUrl(),
            company.getCountry(),
            company.getCity(),
            company.getCountries() != null ? company.getCountries() : List.of(),
            activeJobs,
            company.getBrandColor(),
            company.getHeroImageUrl(),
            company.getTagline(),
            company.getAgentName()
        );
    }
}
