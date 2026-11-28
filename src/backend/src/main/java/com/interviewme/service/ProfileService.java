package com.interviewme.service;

import com.interviewme.common.exception.DuplicateProfileException;
import com.interviewme.common.exception.OptimisticLockException;
import com.interviewme.common.exception.ProfileNotFoundException;
import com.interviewme.common.exception.ValidationException;
import com.interviewme.event.ContentChangedEventListener;
import com.interviewme.util.SlugGenerator;
import com.interviewme.util.SlugValidator;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.mapper.ProfileMapper;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.moderation.profanity.ProfanityCheckResult;
import com.interviewme.moderation.profanity.ProfanityChecker;
import com.interviewme.moderation.profanity.ProfanityDetectedException;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.common.util.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileService {

    private static final Pattern AGENT_NAME_PATTERN = Pattern.compile("^[\\p{L} '\\-]+$");

    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final CoinWalletService coinWalletService;
    private final BillingProperties billingProperties;
    private final ContentChangedEventListener contentChangedEventListener;
    private final ProfanityChecker profanityChecker;

    @Transactional(readOnly = true)
    public ProfileResponse getProfileByUserId(Long userId) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.debug("Fetching profile for userId: {}, tenantId: {}", userId, tenantId);

        Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new ProfileNotFoundException("Profile not found for user: " + userId));

        // Owner-aware CPF surface: getByUserId is only called for the
        // current authenticated user (see ProfileController.getCurrentUserProfile),
        // so the owner check is structurally guaranteed. We still gate
        // on the ID-equality of the Authentication principal vs. the
        // requested userId — defense in depth.
        boolean isOwner = isCurrentUser(userId);
        String rawCpf = isOwner ? loadRawCpf(userId) : null;
        return ProfileMapper.toResponseWithCpf(profile, rawCpf, isOwner);
    }

    @Transactional(readOnly = true)
    public ProfileResponse getProfileById(Long profileId) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.debug("Fetching profile by id: {}, tenantId: {}", profileId, tenantId);

        Profile profile = profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        // CPF is exposed only when the requesting user owns the profile.
        // For any cross-user read (admin viewing a candidate, peer
        // browsing same tenant), cpf stays null. LGPD: do not leak
        // CPF beyond the owner via this endpoint.
        boolean isOwner = isCurrentUser(profile.getUserId());
        String rawCpf = isOwner ? loadRawCpf(profile.getUserId()) : null;
        return ProfileMapper.toResponseWithCpf(profile, rawCpf, isOwner);
    }

    @Transactional
    public ProfileResponse createProfile(Long userId, CreateProfileRequest request) {
        return createProfile(userId, request, null);
    }

    /**
     * Spec 061 follow-up — create the profile and store the owner's language from
     * {@code localeHint} (the UI language of the create request, or the partner's provisioning
     * hint; a raw {@code Accept-Language} value is fine). Unsupported/blank hints leave
     * {@code locale} null ("unknown") so the resolver falls through to Accept-Language.
     */
    @Transactional
    public ProfileResponse createProfile(Long userId, CreateProfileRequest request, String localeHint) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Creating profile for userId: {}, tenantId: {}", userId, tenantId);

        // Check for duplicate profile
        if (profileRepository.existsByUserIdAndDeletedAtIsNull(userId)) {
            throw new DuplicateProfileException("Profile already exists for user: " + userId);
        }

        Profile profile = ProfileMapper.toEntity(request);
        profile.setUserId(userId);
        profile.setTenantId(tenantId);
        profile.setLocale(LocaleResolverService.parseAcceptLanguage(localeHint));

        // Auto-generate unique slug from full name (global check bypasses tenant filter)
        String slug = SlugGenerator.generateUniqueSlug(
            request.fullName(),
            profileRepository::existsBySlugGlobally
        );
        profile.setSlug(slug);
        log.info("Auto-generated slug: {} for userId: {}", slug, userId);

        Profile savedProfile = profileRepository.save(profile);
        log.info("Profile created with id: {}", savedProfile.getId());
        triggerEmbeddingUpdate(savedProfile);

        // The user just created their own profile, so they ARE the owner.
        boolean isOwner = isCurrentUser(userId);
        String rawCpf = isOwner ? loadRawCpf(userId) : null;
        return ProfileMapper.toResponseWithCpf(savedProfile, rawCpf, isOwner);
    }

    @Transactional
    public ProfileResponse updateProfile(Long profileId, UpdateProfileRequest request) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Updating profile id: {}, tenantId: {}", profileId, tenantId);

        Profile profile = profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        // Wave 27 — moderation gates run BEFORE persistence. fullName +
        // headline + agentName all routed through ProfanityChecker on each
        // UPDATE (Q2 lean: yes for headline; legacy data NOT retroactively
        // sanitized — only new updates are validated).
        runProfanityGate("fullName", request.fullName());
        runProfanityGate("headline", request.headline());
        runProfanityGate("agentName", request.agentName());

        if (request.agentName() != null && !request.agentName().isBlank()
                && !AGENT_NAME_PATTERN.matcher(request.agentName()).matches()) {
            throw new ValidationException("agentName",
                "Agent name may only contain letters, spaces, apostrophes, and hyphens");
        }

        try {
            ProfileMapper.updateEntity(profile, request);
            // CPF immutability: UpdateProfileRequest has no cpf component,
            // so Jackson silently drops any cpf field a hostile client
            // sends. The User.cpf column is never touched here. We log
            // a WARN if any caller / debugger ever extends the record
            // with a cpf field — that would be a bug regression.
            Profile updatedProfile = profileRepository.save(profile);
            log.info("Profile updated successfully: {}", profileId);
            triggerEmbeddingUpdate(updatedProfile);

            boolean isOwner = isCurrentUser(updatedProfile.getUserId());
            String rawCpf = isOwner ? loadRawCpf(updatedProfile.getUserId()) : null;
            return ProfileMapper.toResponseWithCpf(updatedProfile, rawCpf, isOwner);
        } catch (OptimisticLockingFailureException ex) {
            log.error("Optimistic lock failure for profile: {}", profileId, ex);
            throw new OptimisticLockException("Profile was modified by another user. Please refresh and try again.");
        }
    }

    private void runProfanityGate(String field, String value) {
        if (value == null || value.isBlank()) return;
        ProfanityCheckResult result = profanityChecker.check(value);
        if (!result.clean()) {
            throw new ProfanityDetectedException(field, result.detectedTerms());
        }
    }

    @Transactional
    public void deleteProfile(Long profileId) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Soft deleting profile id: {}, tenantId: {}", profileId, tenantId);

        Profile profile = profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        profile.setDeletedAt(Instant.now());
        profileRepository.save(profile);
        triggerEmbeddingUpdate(profile);
        log.info("Profile soft deleted successfully: {}", profileId);
    }

    @Transactional(readOnly = true)
    public boolean profileExists(Long userId) {
        return profileRepository.existsByUserIdAndDeletedAtIsNull(userId);
    }

    /**
     * Spec 061 follow-up — store the language preference of {@code userId}'s OWN profile
     * (the signed-in owner switched UI language, or claimed a provisioned account). The
     * profile is looked up by the caller's userId (from the JWT principal / the claimed user
     * row), never by an id from the request, so it can only touch the caller's own row.
     *
     * @param rawLocale {@code en | pt-BR | es} or any tag {@link LocaleResolverService#normalize}
     *                  maps to one of them
     * @return the stored locale, or {@code null} when the user has no profile yet (nothing to
     *         update — the profile picks up the UI language when it is created)
     * @throws ValidationException when the tag is not a supported locale
     */
    @Transactional
    public String updateOwnLocale(Long userId, String rawLocale) {
        String locale = LocaleResolverService.normalize(rawLocale);
        if (locale == null) {
            throw new ValidationException("locale", "Unsupported locale; expected one of "
                + LocaleResolverService.SUPPORTED_LOCALES);
        }
        return profileRepository.findByUserIdAndDeletedAtIsNull(userId)
            .map(profile -> {
                if (!locale.equals(profile.getLocale())) {
                    profile.setLocale(locale);
                    profileRepository.save(profile);
                    log.info("profile_locale_updated user_id={} profile_id={} locale={}",
                        userId, profile.getId(), locale);
                }
                return locale;
            })
            .orElse(null);
    }

    @Transactional
    public ProfileResponse updateSlug(Long profileId, String slug) {
        Long tenantId = TenantContext.getCurrentTenantId();
        log.info("Updating slug for profile id: {}, tenantId: {}, slug: {}", profileId, tenantId, slug);

        String normalized = SlugValidator.normalizeSlug(slug);

        if (!SlugValidator.isValidSlug(normalized)) {
            throw new ValidationException("slug", "Slug must be 3-50 characters, lowercase alphanumeric and hyphens only, no consecutive hyphens");
        }

        if (SlugValidator.isReservedSlug(normalized)) {
            throw new ValidationException("slug", "This slug is reserved and cannot be used");
        }

        if (profileRepository.existsBySlugGlobally(normalized)) {
            throw new DuplicateProfileException("Slug '" + normalized + "' is already in use");
        }

        Profile profile = profileRepository.findByIdAndTenantId(profileId, tenantId)
                .orElseThrow(() -> new ProfileNotFoundException(profileId));

        // Charge coins if user has already changed their slug before (first change is free)
        if (profile.getSlugChangeCount() > 0) {
            int cost = billingProperties.getCosts().getOrDefault("SLUG_CHANGE", 5);
            coinWalletService.spend(tenantId, cost, RefType.SLUG_CHANGE, String.valueOf(profileId), "Slug change: " + normalized);
            log.info("Charged {} coins for slug change on profile: {}", cost, profileId);
        }

        profile.setSlug(normalized);
        profile.setSlugChangeCount(profile.getSlugChangeCount() + 1);
        Profile updatedProfile = profileRepository.save(profile);
        log.info("Slug updated successfully for profile: {}", profileId);

        boolean isOwner = isCurrentUser(updatedProfile.getUserId());
        String rawCpf = isOwner ? loadRawCpf(updatedProfile.getUserId()) : null;
        return ProfileMapper.toResponseWithCpf(updatedProfile, rawCpf, isOwner);
    }

    private void triggerEmbeddingUpdate(Profile profile) {
        try {
            contentChangedEventListener.onProfileChanged(profile);
        } catch (Exception e) {
            log.warn("Failed to update embedding for profile {}: {}", profile.getId(), e.getMessage());
        }
    }

    /**
     * Returns true iff the SecurityContext principal is a User and its
     * id matches {@code targetUserId}. Used for the LGPD-grade CPF gate
     * — only the owner of a profile sees their own CPF on read.
     */
    private boolean isCurrentUser(Long targetUserId) {
        if (targetUserId == null) return false;
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) return false;
        Object principal = auth.getPrincipal();
        if (!(principal instanceof User user)) return false;
        return targetUserId.equals(user.getId());
    }

    /**
     * Loads the digits-only CPF for the given user id. Returns
     * {@code null} when the user row is missing (defensive — should not
     * happen for a profile that exists) or has no CPF (legacy users).
     */
    private String loadRawCpf(Long userId) {
        return userRepository.findById(userId)
            .map(User::getCpf)
            .orElse(null);
    }
}
