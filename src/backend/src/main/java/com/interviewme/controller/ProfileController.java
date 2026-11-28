package com.interviewme.controller;

import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.service.ProfileService;
import com.interviewme.dto.publicprofile.SlugCheckResponse;
import com.interviewme.service.PublicProfileService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/profiles")
@RequiredArgsConstructor
@Slf4j
public class ProfileController {

    private final ProfileService profileService;
    private final PublicProfileService publicProfileService;

    private Long extractUserId(Authentication authentication) {
        var user = (com.interviewme.model.User) authentication.getPrincipal();
        return user.getId();
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public ResponseEntity<ProfileResponse> getCurrentUserProfile(Authentication authentication) {
        Long userId = extractUserId(authentication);
        log.info("GET /api/profiles/me - userId: {}", userId);

        ProfileResponse profile = profileService.getProfileByUserId(userId);
        return ResponseEntity.ok(profile);
    }

    @GetMapping("/{profileId}")
    @Transactional(readOnly = true)
    public ResponseEntity<ProfileResponse> getProfileById(@PathVariable Long profileId) {
        log.info("GET /api/profiles/{}", profileId);

        ProfileResponse profile = profileService.getProfileById(profileId);
        return ResponseEntity.ok(profile);
    }

    @PostMapping
    @Transactional
    public ResponseEntity<ProfileResponse> createProfile(
            Authentication authentication,
            @Valid @RequestBody CreateProfileRequest request,
            @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
        Long userId = extractUserId(authentication);
        log.info("POST /api/profiles - userId: {}", userId);

        // Spec 061 follow-up — the UI language of this request becomes the owner's stored locale.
        ProfileResponse profile = profileService.createProfile(userId, request, acceptLanguage);
        return ResponseEntity.status(HttpStatus.CREATED).body(profile);
    }

    @PutMapping("/{profileId}")
    @Transactional
    public ResponseEntity<ProfileResponse> updateProfile(
            @PathVariable Long profileId,
            @Valid @RequestBody UpdateProfileRequest request) {
        log.info("PUT /api/profiles/{}", profileId);

        ProfileResponse profile = profileService.updateProfile(profileId, request);
        return ResponseEntity.ok(profile);
    }

    @DeleteMapping("/{profileId}")
    @Transactional
    public ResponseEntity<Void> deleteProfile(@PathVariable Long profileId) {
        log.info("DELETE /api/profiles/{}", profileId);

        profileService.deleteProfile(profileId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/exists")
    @Transactional(readOnly = true)
    public ResponseEntity<Boolean> checkProfileExists(Authentication authentication) {
        Long userId = extractUserId(authentication);
        log.info("GET /api/profiles/exists - userId: {}", userId);

        boolean exists = profileService.profileExists(userId);
        return ResponseEntity.ok(exists);
    }

    @GetMapping("/slug/check")
    @Transactional(readOnly = true)
    public ResponseEntity<SlugCheckResponse> checkSlugAvailability(@RequestParam String slug) {
        log.info("GET /api/profiles/slug/check - slug: {}", slug);
        SlugCheckResponse response = publicProfileService.checkSlugAvailability(slug);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{profileId}/slug")
    @Transactional
    public ResponseEntity<ProfileResponse> updateSlug(
            @PathVariable Long profileId,
            @RequestBody Map<String, String> body) {
        String slug = body.get("slug");
        log.info("PUT /api/profiles/{}/slug - slug: {}", profileId, slug);

        ProfileResponse profile = profileService.updateSlug(profileId, slug);
        return ResponseEntity.ok(profile);
    }

    /** Spec 061 follow-up — body of {@code PUT /api/profiles/me/locale}. */
    public record UpdateLocaleRequest(@NotBlank @Size(max = 10) String locale) {}

    /** {@code locale} = the stored value, or null when the caller has no profile yet. */
    public record UpdateLocaleResponse(String locale, boolean updated) {}

    /**
     * Spec 061 follow-up — the signed-in owner switched UI language: store it on their own
     * profile so owner-facing output (emails, AI text without a request) follows it. Scoped
     * to the JWT principal's userId; there is no profile id in the path.
     */
    @PutMapping("/me/locale")
    @Transactional
    public ResponseEntity<UpdateLocaleResponse> updateOwnLocale(
            Authentication authentication,
            @Valid @RequestBody UpdateLocaleRequest request) {
        Long userId = extractUserId(authentication);
        String stored = profileService.updateOwnLocale(userId, request.locale());
        log.info("PUT /api/profiles/me/locale - userId: {} stored: {}", userId, stored);
        return ResponseEntity.ok(new UpdateLocaleResponse(stored, stored != null));
    }
}
