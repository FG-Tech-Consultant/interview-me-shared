package com.interviewme.service;

import com.interviewme.auth.JwtIssuanceService;
import com.interviewme.common.dto.ClaimRequest;
import com.interviewme.common.dto.RegisterRequest;
import com.interviewme.event.UserRegisteredEvent;
import com.interviewme.model.Profile;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.util.TokenHashUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 061 follow-up (1.100.1) — the claim's UI language lands on the provisioned profile,
 * and the register request's UI language reaches the welcome e-mail.
 */
class AuthServiceLocaleTest {

    private UserRepository userRepository;
    private TenantRepository tenantRepository;
    private ProfileRepository profileRepository;
    private ApplicationEventPublisher eventPublisher;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        tenantRepository = mock(TenantRepository.class);
        profileRepository = mock(ProfileRepository.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("hash");
        JwtIssuanceService jwt = mock(JwtIssuanceService.class);
        when(jwt.issueForUser(any())).thenReturn("jwt");
        authService = new AuthService(userRepository, tenantRepository, encoder, jwt,
            mock(AuthenticationManager.class), eventPublisher, profileRepository);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private User unclaimedUser() {
        User u = new User();
        u.setId(42L);
        u.setEmail("pro@example.test");
        u.setTenantId(9L);
        u.setClaimTokenExpiresAt(OffsetDateTime.now().plusDays(1));
        when(userRepository.findByClaimTokenHash(TokenHashUtil.sha256Hex("tok"))).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void claim_storesTheClaimersUiLanguageOnTheirProfile() {
        unclaimedUser();
        Profile profile = new Profile();
        profile.setLocale("en"); // partner's provisioning hint
        when(profileRepository.findByUserIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(profile));

        authService.claim(new ClaimRequest("tok", "password123", true, "es"));

        assertThat(profile.getLocale()).isEqualTo("es");
        verify(profileRepository).save(profile);
    }

    @Test
    void claim_withoutUsableHint_keepsTheProfileLocale() {
        unclaimedUser();

        authService.claim(new ClaimRequest("tok", "password123", true, "fr"));

        verify(profileRepository, never()).findByUserIdAndDeletedAtIsNull(any());
    }

    @Test
    void register_passesTheNormalizedUiLanguageToTheWelcomeEvent() {
        when(userRepository.findByEmail("new@example.test")).thenReturn(Optional.empty());
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
            Tenant t = inv.getArgument(0);
            t.setId(9L);
            return t;
        });
        RegisterRequest req = mock(RegisterRequest.class);
        when(req.email()).thenReturn("new@example.test");
        when(req.password()).thenReturn("password123");
        when(req.tenantName()).thenReturn("Ana");
        when(req.locale()).thenReturn("pt");

        authService.register(req);

        ArgumentCaptor<UserRegisteredEvent> event = ArgumentCaptor.forClass(UserRegisteredEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().locale()).isEqualTo("pt-BR");
    }
}
