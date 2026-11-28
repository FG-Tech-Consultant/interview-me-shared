package com.interviewme.service;

import com.interviewme.model.Company;
import com.interviewme.model.Profile;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.ProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PM Gap B — verifies the fallback chain
 *   profile.locale -> company.locale -> 'en'
 * for AI-text-generation locale resolution.
 */
class LocaleResolverServiceTest {

    private ProfileRepository profileRepository;
    private CompanyRepository companyRepository;
    private LocaleResolverService resolver;

    @BeforeEach
    void setUp() {
        profileRepository = mock(ProfileRepository.class);
        companyRepository = mock(CompanyRepository.class);
        resolver = new LocaleResolverService(profileRepository, companyRepository);
    }

    @Test
    void resolve_userProfileLocale_takesPrecedenceOverCompany() {
        Profile profile = new Profile();
        profile.setLocale("pt-BR");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.of(profile));

        String locale = resolver.resolve(7L, 42L);

        assertThat(locale).isEqualTo("pt-BR");
        verify(companyRepository, never()).findByTenantId(7L);
    }

    @Test
    void resolve_blankProfileLocale_fallsThroughToCompany() {
        Profile profile = new Profile();
        profile.setLocale("  ");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.of(profile));

        Company company = new Company();
        company.setLocale("es-MX");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, 42L);

        assertThat(locale).isEqualTo("es-MX");
    }

    @Test
    void resolve_noProfile_fallsToCompanyLocale() {
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.empty());

        Company company = new Company();
        company.setLocale("pt-BR");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, 42L);

        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_nullUserId_skipsProfileLookup_usesCompany() {
        Company company = new Company();
        company.setLocale("pt-BR");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, null);

        assertThat(locale).isEqualTo("pt-BR");
        verify(profileRepository, never()).findByUserIdAndDeletedAtIsNull(any());
    }

    @Test
    void resolve_neitherProfileNorCompany_returnsEnglishFallback() {
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.empty());
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.empty());

        String locale = resolver.resolve(7L, 42L);

        assertThat(locale).isEqualTo("en");
    }

    @Test
    void resolve_companyLocaleBlank_returnsEnglishFallback() {
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.empty());
        Company company = new Company();
        company.setLocale("");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, 42L);

        assertThat(locale).isEqualTo("en");
    }

    @Test
    void resolve_nullTenantAndUser_returnsEnglishFallback() {
        String locale = resolver.resolve(null, null);
        assertThat(locale).isEqualTo("en");
    }

    @Test
    void defaultLocaleConstant_isEn() {
        assertThat(LocaleResolverService.DEFAULT_LOCALE).isEqualTo("en");
    }

    // -- Agent A: Accept-Language header resolution -----------------------

    @Test
    void resolve_acceptLanguageBrazilian_winsOverCompanyForAnonymous() {
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.empty());

        String locale = resolver.resolve(7L, null, "pt-BR,pt;q=0.9,en;q=0.5");

        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_acceptLanguagePortugueseGeneric_normalizesToPtBR() {
        String locale = resolver.resolve(7L, null, "pt;q=0.9");
        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_acceptLanguageEnglish_returnsEn() {
        String locale = resolver.resolve(7L, null, "en-US,en;q=0.9");
        assertThat(locale).isEqualTo("en");
    }

    @Test
    void resolve_unsupportedAcceptLanguage_fallsThroughToCompany() {
        Company company = new Company();
        company.setLocale("pt-BR");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, null, "fr-FR,fr;q=0.9");

        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_profileLocale_stillBeatsAcceptLanguage() {
        Profile profile = new Profile();
        profile.setLocale("pt-BR");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.of(profile));

        String locale = resolver.resolve(7L, 42L, "en-US");

        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_blankProfileWithAcceptLanguage_usesAcceptLanguageOverCompany() {
        Profile profile = new Profile();
        profile.setLocale("");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L))
            .thenReturn(Optional.of(profile));
        Company company = new Company();
        company.setLocale("en");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        String locale = resolver.resolve(7L, 42L, "pt-BR");

        assertThat(locale).isEqualTo("pt-BR");
    }

    @Test
    void resolve_blankAcceptLanguage_treatedAsNull() {
        Company company = new Company();
        company.setLocale("pt-BR");
        when(companyRepository.findByTenantId(7L)).thenReturn(Optional.of(company));

        assertThat(resolver.resolve(7L, null, "  ")).isEqualTo("pt-BR");
        assertThat(resolver.resolve(7L, null, "")).isEqualTo("pt-BR");
    }

    @Test
    void parseAcceptLanguage_handlesNullAndBlank() {
        assertThat(LocaleResolverService.parseAcceptLanguage(null)).isNull();
        assertThat(LocaleResolverService.parseAcceptLanguage("")).isNull();
        assertThat(LocaleResolverService.parseAcceptLanguage("   ")).isNull();
    }

    @Test
    void humanLanguageName_mapsKnownLocales() {
        assertThat(LocaleResolverService.humanLanguageName("pt-BR")).isEqualTo("Portuguese (Brazil)");
        assertThat(LocaleResolverService.humanLanguageName("pt")).isEqualTo("Portuguese (Brazil)");
        assertThat(LocaleResolverService.humanLanguageName("en")).isEqualTo("English");
        assertThat(LocaleResolverService.humanLanguageName("en-US")).isEqualTo("English");
        assertThat(LocaleResolverService.humanLanguageName(null)).isEqualTo("English");
        assertThat(LocaleResolverService.humanLanguageName("fr-FR")).isEqualTo("English");
        assertThat(LocaleResolverService.humanLanguageName("es")).isEqualTo("Spanish");
        assertThat(LocaleResolverService.humanLanguageName("es-419")).isEqualTo("Spanish");
    }

    // ── Spec 061 — Spanish is the third supported locale ─────────────────

    @Test
    void resolve_acceptLanguageSpanish_normalizesToEs() {
        assertThat(resolver.resolve(7L, null, "es-ES,es;q=0.9,en;q=0.8")).isEqualTo("es");
        assertThat(resolver.resolve(7L, null, "es-419")).isEqualTo("es");
        assertThat(resolver.resolve(7L, null, "es")).isEqualTo("es");
    }

    @Test
    void normalize_mapsTheThreeSupportedFamiliesOnly() {
        assertThat(LocaleResolverService.normalize("pt")).isEqualTo("pt-BR");
        assertThat(LocaleResolverService.normalize("pt-PT")).isEqualTo("pt-BR");
        assertThat(LocaleResolverService.normalize("EN-gb")).isEqualTo("en");
        assertThat(LocaleResolverService.normalize("es_MX")).isEqualTo("es");
        assertThat(LocaleResolverService.normalize("fr-FR")).isNull();
        assertThat(LocaleResolverService.normalize("de")).isNull();
        assertThat(LocaleResolverService.normalize(" ")).isNull();
        assertThat(LocaleResolverService.normalize(null)).isNull();
    }

    @Test
    void supportedLocales_areEnPtBrEs() {
        assertThat(LocaleResolverService.SUPPORTED_LOCALES).containsExactly("en", "pt-BR", "es");
    }

    // ── Spec 061 follow-up (1.100.1): profile.locale null = unknown ─────────────

    @Test
    void newProfile_hasUnknownLocale_notEnglish() {
        assertThat(new Profile().getLocale()).isNull();
    }

    @Test
    void resolve_unknownProfileLocale_fallsThroughToAcceptLanguage() {
        Profile profile = new Profile(); // locale never set (was the 'en' default that pinned everyone)
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(profile));

        assertThat(resolver.resolve(7L, 42L, "pt-BR,pt;q=0.9,en;q=0.8")).isEqualTo("pt-BR");
        assertThat(resolver.resolve(7L, 42L, "es-MX")).isEqualTo("es");
        verify(companyRepository, never()).findByTenantId(7L);
    }

    @Test
    void resolve_storedProfileLocale_winsForOwnerFacingOutput() {
        Profile profile = new Profile();
        profile.setLocale("es");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(profile));

        assertThat(resolver.resolve(7L, 42L, "en-US")).isEqualTo("es");
    }

    @Test
    void resolve_visitorPath_withoutUserId_neverReadsAProfile() {
        // Visitor-facing callers (public job-fit chat, application chat) pass userId = null:
        // the visitor's own Accept-Language decides, the job owner's profile is never consulted.
        assertThat(resolver.resolve(7L, null, "es")).isEqualTo("es");
        verify(profileRepository, never()).findByUserIdAndDeletedAtIsNull(any());
    }

    @Test
    void parseAcceptLanguage_acceptsBareTagsAndFullHeaders() {
        assertThat(LocaleResolverService.parseAcceptLanguage("pt-BR")).isEqualTo("pt-BR");
        assertThat(LocaleResolverService.parseAcceptLanguage("es-419,es;q=0.9")).isEqualTo("es");
        assertThat(LocaleResolverService.parseAcceptLanguage("fr-FR,fr;q=0.9")).isNull();
        assertThat(LocaleResolverService.parseAcceptLanguage(null)).isNull();
    }

    private static <T> T any() {
        return org.mockito.ArgumentMatchers.any();
    }
}
