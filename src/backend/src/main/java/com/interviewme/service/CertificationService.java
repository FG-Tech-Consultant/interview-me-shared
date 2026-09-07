package com.interviewme.service;

import com.interviewme.common.exception.ProfileNotFoundException;
import com.interviewme.common.exception.ValidationException;
import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.certification.CertificationResponse;
import com.interviewme.dto.certification.CreateCertificationRequest;
import com.interviewme.model.Certification;
import com.interviewme.model.Profile;
import com.interviewme.repository.CertificationRepository;
import com.interviewme.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class CertificationService {

    private final CertificationRepository certificationRepository;
    private final ProfileRepository profileRepository;

    @Transactional
    public CertificationResponse create(Long profileId, CreateCertificationRequest request) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Creating certification record for profileId: {}, tenantId: {}", profileId, tenantId);

        Profile profile = profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        // Validate dates if both provided
        if (request.expiryDate() != null && request.issueDate() != null
                && request.expiryDate().isBefore(request.issueDate())) {
            throw new ValidationException("expiryDate", "Expiry date cannot be before issue date");
        }

        Certification certification = new Certification();
        certification.setName(request.name());
        certification.setIssuingOrganization(request.issuingOrganization());
        certification.setIssueDate(request.issueDate());
        certification.setExpiryDate(request.expiryDate());
        certification.setCredentialUrl(request.credentialUrl());
        certification.setVisibility(request.visibility() != null ? request.visibility() : "private");
        certification.setProfileId(profile.getId());
        certification.setTenantId(tenantId);

        Certification savedCertification = certificationRepository.save(certification);
        log.info("Certification record created with id: {}", savedCertification.getId());

        return toResponse(savedCertification);
    }

    @Transactional(readOnly = true)
    public List<CertificationResponse> listByProfile(Long profileId) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.debug("Fetching certification records for profileId: {}, tenantId: {}", profileId, tenantId);

        // Verify profile exists and belongs to tenant
        profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        List<Certification> certifications = certificationRepository.findByProfileIdAndDeletedAtIsNull(profileId);
        return certifications.stream()
                .map(CertificationService::toResponse)
                .collect(Collectors.toList());
    }

    private static CertificationResponse toResponse(Certification entity) {
        return new CertificationResponse(
            entity.getId(),
            entity.getTenantId(),
            entity.getProfileId(),
            entity.getName(),
            entity.getIssuingOrganization(),
            entity.getIssueDate(),
            entity.getExpiryDate(),
            entity.getCredentialUrl(),
            entity.getVisibility(),
            entity.getCreatedAt(),
            entity.getUpdatedAt(),
            entity.getVersion()
        );
    }
}
