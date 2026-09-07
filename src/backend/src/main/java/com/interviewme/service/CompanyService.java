package com.interviewme.service;

import com.interviewme.dto.company.*;
import com.interviewme.mapper.CompanyMapper;
import com.interviewme.model.Company;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.moderation.accessibility.AccessibilityValidator;
import com.interviewme.moderation.accessibility.InvalidContrastException;
import com.interviewme.moderation.profanity.ProfanityCheckResult;
import com.interviewme.moderation.profanity.ProfanityChecker;
import com.interviewme.moderation.profanity.ProfanityDetectedException;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.security.JwtService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class CompanyService {

    /**
     * Wave 27 — agent_name allowed character set: Unicode letters, spaces,
     * apostrophes, hyphens. Reject digits-only / symbols-only / whitespace-only.
     */
    private static final Pattern AGENT_NAME_PATTERN = Pattern.compile("^[\\p{L} '\\-]+$");

    private final CompanyRepository companyRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final ProfanityChecker profanityChecker;
    private final AccessibilityValidator accessibilityValidator;
    private final JobPostingRepository jobPostingRepository;

    @Transactional
    public CompanyRegistrationResponse registerCompany(CompanyRegistrationRequest request) {
        log.info("Registering company: {}", request.companyName());

        // Check if email already exists
        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new IllegalArgumentException("Email already registered");
        }

        // 1. Create Tenant
        Tenant tenant = new Tenant();
        tenant.setName(request.companyName());
        tenant = tenantRepository.save(tenant);

        // 2. Create User with COMPANY_ADMIN role
        User user = new User();
        user.setTenantId(tenant.getId());
        user.setEmail(request.email());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole("COMPANY_ADMIN");
        user = userRepository.save(user);

        // 3. Create Company
        Company company = new Company();
        company.setTenantId(tenant.getId());
        company.setName(request.companyName());
        company.setSector(request.sector());
        company.setSize(request.size());
        company.setWebsite(request.website());
        company.setCountry(request.country());
        company.setCity(request.city());
        company.setDescription(request.description());
        // Wave 30.1 — auto-generate canonical slug at creation so /jobs/{companySlug}/{jobSlug}
        // hierarchical URLs work for fresh tenants without a manual save round-trip.
        company.setSlug(generateUniqueCompanySlug(request.companyName()));
        company = companyRepository.save(company);

        // 4. Generate JWT token
        String token = jwtService.generateToken(user.getEmail(), tenant.getId());

        log.info("Company registered successfully: id={}, tenantId={}", company.getId(), tenant.getId());
        return new CompanyRegistrationResponse(company.getId(), token, "Company registered successfully");
    }

    @Transactional(readOnly = true)
    public CompanyProfileDto getProfile(Long tenantId) {
        Company company = companyRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Company not found for tenant: " + tenantId));
        return CompanyMapper.toProfileDto(company, isCompanySlugFrozen(company.getId()));
    }

    @Transactional
    public CompanyProfileDto updateProfile(Long tenantId, CompanyUpdateRequest request) {
        Company company = companyRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Company not found for tenant: " + tenantId));

        // Wave 27 — branding & moderation validation runs BEFORE persistence.
        validateBranding(request);

        // Wave 30 — companySlug is frozen once at least one PUBLIC (ACTIVE)
        // job exists. Prevents cascading-redirect URL chains when the
        // hierarchical /jobs/{companySlug}/{jobSlug} URLs are already
        // indexed by Google.
        if (request.slug() != null && !request.slug().equals(company.getSlug())
                && isCompanySlugFrozen(company.getId())) {
            throw new CompanySlugFrozenException(company.getSlug());
        }

        CompanyMapper.updateEntity(company, request);

        // Wave 30.1 — backfill slug for legacy companies (slug=NULL) on first save
        // so they participate in canonical /jobs/{companySlug}/{jobSlug} URLs.
        // Tenant gate already enforced by findByTenantId above.
        if (company.getSlug() == null || company.getSlug().isBlank()) {
            String baseName = company.getName();
            if (baseName != null && !baseName.isBlank()) {
                company.setSlug(generateUniqueCompanySlug(baseName));
                log.info("auto_slug_backfilled tenant_id={} company_id={} slug={}",
                    tenantId, company.getId(), company.getSlug());
            }
        }

        company = companyRepository.save(company);
        log.info("branding_updated tenant_id={} company_id={}", tenantId, company.getId());
        return CompanyMapper.toProfileDto(company, isCompanySlugFrozen(company.getId()));
    }

    /** Wave 30 — true if company has any non-deleted ACTIVE job. */
    @Transactional(readOnly = true)
    public boolean isCompanySlugFrozen(Long companyId) {
        return jobPostingRepository.existsByCompanyIdAndStatusAndDeletedAtIsNull(
            companyId, JobPostingStatus.ACTIVE);
    }

    /** Wave 30 — companySlug change rejected because PUBLIC jobs exist. */
    public static class CompanySlugFrozenException extends RuntimeException {
        private final String currentSlug;
        public CompanySlugFrozenException(String currentSlug) {
            super("Company slug is frozen because PUBLIC jobs are live. Current slug: " + currentSlug);
            this.currentSlug = currentSlug;
        }
        public String getCurrentSlug() { return currentSlug; }
    }

    private void validateBranding(CompanyUpdateRequest request) {
        // Brand color — WCAG AA against white. Bean Validation already
        // enforced #RRGGBB shape, so isValidHex check is defensive only.
        if (request.brandColor() != null && !request.brandColor().isBlank()) {
            if (!accessibilityValidator.isValidHex(request.brandColor())) {
                throw new IllegalArgumentException("Brand color must be #RRGGBB hex format");
            }
            double ratio = accessibilityValidator.contrastRatioAgainstWhite(request.brandColor());
            double rounded = Math.round(ratio * 100.0) / 100.0;

            // Issue D (2026-05-06) — admin can explicitly acknowledge the
            // low-contrast risk and force the save. We still reject anything
            // below the hard floor (genuinely unreadable, e.g. white-on-white)
            // regardless of the override.
            boolean acknowledged = Boolean.TRUE.equals(request.acknowledgeLowContrast());

            if (ratio < AccessibilityValidator.HARD_FLOOR_RATIO) {
                // Hard floor: never honoured even with override.
                throw new InvalidContrastException(
                    rounded,
                    AccessibilityValidator.AA_MIN_RATIO);
            }
            if (ratio < AccessibilityValidator.AA_MIN_RATIO) {
                if (!acknowledged) {
                    throw new InvalidContrastException(
                        rounded,
                        AccessibilityValidator.AA_MIN_RATIO);
                }
                // Override path — log a warning so we have a paper trail
                // until the W28 audit table picks it up.
                // TODO (W28 P2) — emit an explicit audit row for this
                // override: subject=tenant, action=brand_color_override,
                // payload={ color, ratio }.
                log.warn("brand_color_low_contrast_override accepted: color={} ratio={} min={}",
                    request.brandColor(), rounded, AccessibilityValidator.AA_MIN_RATIO);
            }
        }

        // Profanity gates — name + tagline + agentName (Q2 lean: validate
        // public-facing names on every UPDATE going forward).
        runProfanityGate("name", request.name());
        runProfanityGate("tagline", request.tagline());
        runProfanityGate("agentName", request.agentName());

        // Agent name charset — Unicode letters + space + apostrophe + hyphen.
        if (request.agentName() != null && !request.agentName().isBlank()) {
            if (!AGENT_NAME_PATTERN.matcher(request.agentName()).matches()) {
                throw new IllegalArgumentException(
                    "Agent name may only contain letters, spaces, apostrophes, and hyphens");
            }
        }
    }

    private void runProfanityGate(String field, String value) {
        if (value == null || value.isBlank()) return;
        ProfanityCheckResult result = profanityChecker.check(value);
        if (!result.clean()) {
            throw new ProfanityDetectedException(field, result.detectedTerms());
        }
    }

    /**
     * Wave 30.1 — generate a unique company slug from the company name.
     * Strips diacritics (NFD + combining-mark removal), lowercases, replaces
     * non-alphanumerics with hyphens, collapses repeats, and appends a short
     * random suffix on collision. Idempotent same as JobPostingService.generateSlug.
     */
    String generateUniqueCompanySlug(String name) {
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        String base = normalized.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s-]", "")
            .replaceAll("\\s+", "-")
            .replaceAll("-+", "-")
            .replaceAll("^-|-$", "");

        if (base.isBlank()) {
            base = "company";
        }
        if (base.length() > 80) base = base.substring(0, 80);

        String slug = base;
        int attempt = 0;
        while (companyRepository.existsBySlug(slug)) {
            attempt++;
            String suffix = UUID.randomUUID().toString().substring(0, 6);
            slug = base + "-" + suffix;
            if (slug.length() > 80) slug = slug.substring(0, 80);
            if (attempt > 10) break;
        }
        return slug;
    }

    @Transactional(readOnly = true)
    public CompanyDashboardDto getDashboardMetrics(Long tenantId) {
        Company company = companyRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Company not found for tenant: " + tenantId));
        // Placeholder metrics - will be populated when job postings are implemented
        return new CompanyDashboardDto(
            company.getName(),
            0L,
            0L,
            0L
        );
    }
}
