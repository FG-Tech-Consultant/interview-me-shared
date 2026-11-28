package com.interviewme.service;

import com.interviewme.common.util.TenantContext;
import com.interviewme.config.NotificationProperties;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.dto.certification.CertificationResponse;
import com.interviewme.dto.certification.CreateCertificationRequest;
import com.interviewme.dto.education.CreateEducationRequest;
import com.interviewme.dto.education.EducationResponse;
import com.interviewme.dto.experience.CreateProjectRequest;
import com.interviewme.dto.experience.CreateStoryRequest;
import com.interviewme.dto.experience.ProjectResponse;
import com.interviewme.dto.experience.StoryResponse;
import com.interviewme.dto.job.CreateJobExperienceRequest;
import com.interviewme.dto.job.JobExperienceResponse;
import com.interviewme.dto.partner.PartnerAddSkillRequest;
import com.interviewme.dto.partner.ProvisionProfessionalRequest;
import com.interviewme.dto.partner.ProvisionedProfessionalResponse;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.skill.AddUserSkillDto;
import com.interviewme.dto.skill.UserSkillDto;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.util.TokenHashUtil;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.function.Function;

/**
 * Spec 041 — partner integration: a trusted external system (scope
 * {@code professionals:provision}) creates professional accounts and populates
 * their resume as the "result of the mentorship". Each provisioned professional
 * gets its own tenant (consistent with first-party registration); the partner
 * may only touch professionals IT provisioned ({@code provisioned_by_client_id}).
 *
 * <p>The public-API chain sets {@link TenantContext} to the PARTNER's tenant.
 * Provisioning creates NEW tenants and population writes into the PROFESSIONAL's
 * tenant, so every method swaps the thread-local tenant and restores it in a
 * finally block. The {@code tenantFilter} aspect reads {@link TenantContext} per
 * repository call, so the swap is what routes reads/writes to the right tenant.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PartnerProvisioningService {

    private static final long CLAIM_TOKEN_TTL_DAYS = 30;

    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final ProfileRepository profileRepository;
    private final SkillRepository skillRepository;
    private final ProfileService profileService;
    private final JobExperienceService jobExperienceService;
    private final EducationService educationService;
    private final UserSkillService userSkillService;
    private final ExperienceProjectService experienceProjectService;
    private final StoryService storyService;
    private final CertificationService certificationService;
    private final ConsentAuditService consentAuditService;
    private final NotificationProperties notificationProperties;

    @Transactional
    public ProvisionedProfessionalResponse provision(String partnerClientId, ProvisionProfessionalRequest req) {
        Long partnerTenant = TenantContext.getCurrentTenantId();
        try {
            // Create globally (like registration): clear the partner tenant so
            // the email-uniqueness check + new tenant/user are not tenant-scoped.
            TenantContext.clear();
            if (userRepository.existsByEmail(req.email())) {
                throw new IllegalArgumentException("errors.emailAlreadyRegistered");
            }

            Tenant tenant = new Tenant();
            // tenant.name is globally UNIQUE — a bare fullName collides for
            // common names. Qualify with the (unique) email so provisioning
            // never 500s on a duplicate; cap at the column length.
            String tenantName = req.fullName() + " (" + req.email() + ")";
            if (tenantName.length() > 255) {
                tenantName = tenantName.substring(0, 255);
            }
            tenant.setName(tenantName);
            tenant.setCreatedAt(OffsetDateTime.now());
            tenant = tenantRepository.save(tenant);

            String rawClaimToken = TokenHashUtil.randomToken();
            User user = new User();
            user.setEmail(req.email());
            user.setPasswordHash(null); // unclaimed — no login until the pro sets one
            user.setTenantId(tenant.getId());
            user.setProvisionedByClientId(partnerClientId);
            user.setClaimTokenHash(TokenHashUtil.sha256Hex(rawClaimToken));
            user.setClaimTokenExpiresAt(OffsetDateTime.now().plusDays(CLAIM_TOKEN_TTL_DAYS));
            user.setCreatedAt(OffsetDateTime.now());
            user = userRepository.save(user);

            // Create the profile inside the NEW tenant, private by default.
            TenantContext.setTenantId(tenant.getId());
            CreateProfileRequest profileReq = new CreateProfileRequest(
                req.fullName(), req.headline(), req.summary(), req.location(),
                req.languages(), req.professionalLinks(), null, "private");
            // Spec 061 follow-up — the partner's locale hint is the professional's first known
            // language (normalized; unsupported -> null). The claim overrides it with the UI language.
            profileService.createProfile(user.getId(), profileReq, req.locale());
            Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(user.getId())
                .orElseThrow(() -> new EntityNotFoundException("profile not created"));

            String locale = req.locale() != null && !req.locale().isBlank() ? req.locale() : "en";
            consentAuditService.recordPartnerProvisionConsent(
                user.getId(), tenant.getId(), partnerClientId, req.externalRef(), locale);

            String claimUrl = notificationProperties.getBaseUrl() + "/claim?token=" + rawClaimToken;
            log.info("partner_provision client={} professional_id={} tenant={} ref={}",
                partnerClientId, user.getId(), tenant.getId(), req.externalRef());
            return new ProvisionedProfessionalResponse(user.getId(), profile.getSlug(), "unclaimed", claimUrl);
        } finally {
            TenantContext.setTenantId(partnerTenant);
        }
    }

    // ── Population — each runs inside the professional's tenant ──────────────

    public JobExperienceResponse addExperience(String clientId, Long professionalId, CreateJobExperienceRequest req) {
        return withProfessional(clientId, professionalId, pid -> jobExperienceService.createJobExperience(pid, req));
    }

    public EducationResponse addEducation(String clientId, Long professionalId, CreateEducationRequest req) {
        return withProfessional(clientId, professionalId, pid -> educationService.createEducation(pid, req));
    }

    public CertificationResponse addCertification(String clientId, Long professionalId, CreateCertificationRequest req) {
        return withProfessional(clientId, professionalId, pid -> certificationService.create(pid, req));
    }

    public UserSkillDto addSkill(String clientId, Long professionalId, PartnerAddSkillRequest req) {
        return withProfessional(clientId, professionalId, pid -> {
            // Resolve the global skill catalog by name (find-or-create), mirroring
            // the LinkedIn importer — partners send names, not catalog ids.
            Skill skill = skillRepository.findByNameIgnoreCase(req.name().trim())
                .orElseGet(() -> {
                    Skill s = new Skill();
                    s.setName(req.name().trim());
                    s.setCategory("Imported");
                    s.setIsActive(true);
                    return skillRepository.save(s);
                });
            AddUserSkillDto dto = new AddUserSkillDto(
                skill.getId(), req.yearsOfExperience(), req.proficiencyDepth(),
                null, req.confidenceLevel(), null, req.visibility());
            return userSkillService.addSkill(pid, dto);
        });
    }

    public ProjectResponse addProject(String clientId, Long professionalId, Long jobExperienceId, CreateProjectRequest req) {
        // The professional's tenant filter guarantees jobExperienceId belongs to
        // THIS professional; a job from another tenant 404s.
        return withProfessional(clientId, professionalId,
            pid -> experienceProjectService.createProject(jobExperienceId, req));
    }

    public StoryResponse addStory(String clientId, Long professionalId, Long projectId, CreateStoryRequest req) {
        return withProfessional(clientId, professionalId,
            pid -> storyService.createStory(projectId, req));
    }

    /**
     * Resolve the target professional (cross-tenant), assert the caller
     * provisioned it, then run {@code action} with {@link TenantContext} bound to
     * the professional's tenant and its {@code profileId} supplied. A professional
     * not provisioned by this partner is reported as not-found (no existence leak).
     */
    private <T> T withProfessional(String partnerClientId, Long professionalId, Function<Long, T> action) {
        Long partnerTenant = TenantContext.getCurrentTenantId();
        try {
            TenantContext.clear();
            User pro = userRepository.findById(professionalId)
                .filter(u -> partnerClientId.equals(u.getProvisionedByClientId()))
                .orElseThrow(() -> new EntityNotFoundException("professional not found: " + professionalId));
            TenantContext.setTenantId(pro.getTenantId());
            Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(pro.getId())
                .orElseThrow(() -> new EntityNotFoundException("profile not found for professional: " + professionalId));
            return action.apply(profile.getId());
        } finally {
            TenantContext.setTenantId(partnerTenant);
        }
    }
}
