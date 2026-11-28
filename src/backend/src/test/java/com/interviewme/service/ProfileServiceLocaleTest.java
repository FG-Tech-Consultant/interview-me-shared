package com.interviewme.service;

import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.common.exception.ValidationException;
import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.event.ContentChangedEventListener;
import com.interviewme.model.Profile;
import com.interviewme.moderation.profanity.ProfanityChecker;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 061 follow-up (1.100.1) — {@code profile.locale} is written from the create request's
 * UI language and from the owner's language switch, normalized to en | pt-BR | es.
 */
class ProfileServiceLocaleTest {

    private ProfileRepository profileRepository;
    private ProfileService service;

    @BeforeEach
    void setUp() {
        profileRepository = mock(ProfileRepository.class);
        service = new ProfileService(profileRepository, mock(UserRepository.class),
            mock(CoinWalletService.class), new BillingProperties(),
            mock(ContentChangedEventListener.class), mock(ProfanityChecker.class));
        TenantContext.setTenantId(7L);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Profile createWith(String localeHint) {
        when(profileRepository.existsByUserIdAndDeletedAtIsNull(42L)).thenReturn(false);
        when(profileRepository.existsBySlugGlobally(anyString())).thenReturn(false);
        when(profileRepository.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));
        CreateProfileRequest req = new CreateProfileRequest(
            "Ana Lima", "Engineer", null, null, null, null, null, null);
        service.createProfile(42L, req, localeHint);
        ArgumentCaptor<Profile> saved = ArgumentCaptor.forClass(Profile.class);
        verify(profileRepository).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void createProfile_storesTheRequestUiLanguage() {
        assertThat(createWith("es").getLocale()).isEqualTo("es");
    }

    @Test
    void createProfile_normalizesAFullAcceptLanguageHeader() {
        assertThat(createWith("pt-BR,pt;q=0.9,en;q=0.8").getLocale()).isEqualTo("pt-BR");
    }

    @Test
    void createProfile_unsupportedOrMissingHint_leavesLocaleUnknown() {
        assertThat(createWith("fr-FR").getLocale()).isNull();
    }

    @Test
    void createProfile_twoArgOverload_leavesLocaleUnknown() {
        when(profileRepository.existsByUserIdAndDeletedAtIsNull(42L)).thenReturn(false);
        when(profileRepository.existsBySlugGlobally(anyString())).thenReturn(false);
        when(profileRepository.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));
        service.createProfile(42L, new CreateProfileRequest(
            "Ana Lima", "Engineer", null, null, null, null, null, null));
        ArgumentCaptor<Profile> saved = ArgumentCaptor.forClass(Profile.class);
        verify(profileRepository).save(saved.capture());
        assertThat(saved.getValue().getLocale()).isNull();
    }

    @Test
    void updateOwnLocale_normalizesAndStoresOnTheCallersProfile() {
        Profile own = new Profile();
        own.setUserId(42L);
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(own));

        assertThat(service.updateOwnLocale(42L, "es-MX")).isEqualTo("es");
        assertThat(own.getLocale()).isEqualTo("es");
        verify(profileRepository).save(own);
    }

    @Test
    void updateOwnLocale_sameValue_doesNotWrite() {
        Profile own = new Profile();
        own.setLocale("pt-BR");
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(own));

        assertThat(service.updateOwnLocale(42L, "pt-BR")).isEqualTo("pt-BR");
        verify(profileRepository, never()).save(any(Profile.class));
    }

    @Test
    void updateOwnLocale_noProfileYet_isANoOp() {
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.empty());

        assertThat(service.updateOwnLocale(42L, "en")).isNull();
        verify(profileRepository, never()).save(any(Profile.class));
    }

    @Test
    void updateOwnLocale_unsupportedLocale_isRejected() {
        assertThatThrownBy(() -> service.updateOwnLocale(42L, "fr"))
            .isInstanceOf(ValidationException.class);
        verify(profileRepository, never()).findByUserIdAndDeletedAtIsNull(any());
    }
}
