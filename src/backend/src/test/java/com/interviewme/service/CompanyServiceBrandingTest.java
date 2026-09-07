package com.interviewme.service;

import com.interviewme.dto.company.CompanyUpdateRequest;
import com.interviewme.model.Company;
import com.interviewme.moderation.accessibility.AccessibilityValidator;
import com.interviewme.moderation.accessibility.InvalidContrastException;
import com.interviewme.moderation.profanity.ProfanityCheckResult;
import com.interviewme.moderation.profanity.ProfanityChecker;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Issue D (2026-05-06) — covers the
 * {@code acknowledgeLowContrast} override path on
 * {@link CompanyService#updateProfile(Long, CompanyUpdateRequest)}:
 *
 * <ul>
 *   <li>strict path: low contrast without override → InvalidContrastException</li>
 *   <li>override path: low contrast WITH override → save succeeds</li>
 *   <li>hard floor: ratio &lt; 1.5 with override → still rejected</li>
 *   <li>passing color: contrast OK regardless of override</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("CompanyService — branding contrast override (Issue D)")
class CompanyServiceBrandingTest {

    @Mock private CompanyRepository companyRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private ProfanityChecker profanityChecker;
    @Mock private JobPostingRepository jobPostingRepository;

    // Use the real validator — its math is what we want to gate against.
    private final AccessibilityValidator accessibilityValidator = new AccessibilityValidator();

    private CompanyService service;

    @BeforeEach
    void setUp() {
        service = new CompanyService(
            companyRepository,
            tenantRepository,
            userRepository,
            passwordEncoder,
            jwtService,
            profanityChecker,
            accessibilityValidator,
            jobPostingRepository);

        // Defaults — all profanity checks come back clean.
        lenient().when(profanityChecker.check(anyString()))
            .thenReturn(new ProfanityCheckResult(true, java.util.List.of()));

        // No PUBLIC jobs → slug not frozen.
        lenient().when(jobPostingRepository.existsByCompanyIdAndStatusAndDeletedAtIsNull(
                any(), any())).thenReturn(false);
    }

    private CompanyUpdateRequest req(String brandColor, Boolean ack) {
        return new CompanyUpdateRequest(
            "Acme Inc",                  // name
            null, null, null, null,      // cnpj, website, sector, size
            null, null, null, null,      // description, logoUrl, country, city
            null,                        // countries
            brandColor,
            null,                        // heroImageUrl
            null,                        // tagline
            null,                        // agentName
            null,                        // slug
            null, null, null,            // countryIso2, admin1Code, cityGeonamesId
            null, null,                  // latitude, longitude
            ack                          // acknowledgeLowContrast
        );
    }

    private Company existingCompany() {
        Company c = new Company();
        c.setId(1L);
        c.setTenantId(100L);
        c.setName("Acme Inc");
        c.setSlug("acme-inc");
        return c;
    }

    @Nested
    @DisplayName("Strict path (no override)")
    class StrictPath {

        @Test
        @DisplayName("low-contrast color without override is rejected (sage-blue #6C9DA7 ≈ 2.99:1)")
        void rejectsLowContrastWithoutOverride() {
            when(companyRepository.findByTenantId(100L))
                .thenReturn(Optional.of(existingCompany()));

            assertThatThrownBy(() ->
                service.updateProfile(100L, req("#6C9DA7", null)))
                .isInstanceOf(InvalidContrastException.class)
                .satisfies(ex -> {
                    InvalidContrastException ice = (InvalidContrastException) ex;
                    assertThat(ice.getMinimumRatio()).isEqualTo(4.5);
                    assertThat(ice.getActualRatio()).isLessThan(4.5);
                });
        }

        @Test
        @DisplayName("low-contrast color with acknowledge=false (explicit) is also rejected")
        void rejectsWhenOverrideExplicitlyFalse() {
            when(companyRepository.findByTenantId(100L))
                .thenReturn(Optional.of(existingCompany()));

            assertThatThrownBy(() ->
                service.updateProfile(100L, req("#6C9DA7", Boolean.FALSE)))
                .isInstanceOf(InvalidContrastException.class);
        }
    }

    @Nested
    @DisplayName("Override path (acknowledgeLowContrast=true)")
    class OverridePath {

        @Test
        @DisplayName("sage-blue #6C9DA7 with override saves and persists the color")
        void allowsLowContrastWhenAcknowledged() {
            Company existing = existingCompany();
            when(companyRepository.findByTenantId(100L))
                .thenReturn(Optional.of(existing));
            when(companyRepository.save(any(Company.class)))
                .thenAnswer(inv -> inv.getArgument(0));

            // Sanity: real ratio is < 4.5 but > hard floor 1.5
            double ratio = accessibilityValidator.contrastRatioAgainstWhite("#6C9DA7");
            assertThat(ratio).isLessThan(4.5);
            assertThat(ratio).isGreaterThan(AccessibilityValidator.HARD_FLOOR_RATIO);

            // Should NOT throw.
            service.updateProfile(100L, req("#6C9DA7", Boolean.TRUE));

            assertThat(existing.getBrandColor()).isEqualTo("#6C9DA7");
        }
    }

    @Nested
    @DisplayName("Hard floor (override does NOT bypass)")
    class HardFloor {

        @Test
        @DisplayName("near-white #F8F8F8 (ratio ≈ 1.04) is rejected even with override")
        void rejectsBelowHardFloorEvenWithOverride() {
            when(companyRepository.findByTenantId(100L))
                .thenReturn(Optional.of(existingCompany()));

            // Sanity: ratio is well below the hard floor.
            double ratio = accessibilityValidator.contrastRatioAgainstWhite("#F8F8F8");
            assertThat(ratio).isLessThan(AccessibilityValidator.HARD_FLOOR_RATIO);

            assertThatThrownBy(() ->
                service.updateProfile(100L, req("#F8F8F8", Boolean.TRUE)))
                .isInstanceOf(InvalidContrastException.class);
        }
    }

    @Nested
    @DisplayName("Passing color")
    class PassingColor {

        @Test
        @DisplayName("Material Blue #1976D2 (ratio > 4.5) saves regardless of override")
        void passingColorSavesWithoutOverride() {
            Company existing = existingCompany();
            when(companyRepository.findByTenantId(100L))
                .thenReturn(Optional.of(existing));
            when(companyRepository.save(any(Company.class)))
                .thenAnswer(inv -> inv.getArgument(0));

            service.updateProfile(100L, req("#1976D2", null));

            assertThat(existing.getBrandColor()).isEqualTo("#1976D2");
        }
    }
}
