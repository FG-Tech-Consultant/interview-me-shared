package com.interviewme.service;

import com.interviewme.auth.JwtIssuanceService;
import com.interviewme.common.dto.CompleteProfileRequest;
import com.interviewme.common.dto.UserInfoResponse;
import com.interviewme.model.User;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 2026-05-07 bug fix — verify {@code UserInfoResponse} carries the
 * formatted CPF on {@code /auth/me} so the Profile editor can display
 * it even when no Profile row has been created yet (Google signup →
 * CPF gate → editor before profile creation; {@code /api/profiles/me}
 * returns 404 in that case and the FE used to render
 * "CPF não cadastrado" despite the User row carrying the CPF).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AuthService — CPF surface on /auth/me + completeProfile")
class AuthServiceCpfSurfaceTest {

    @Mock private UserRepository userRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtIssuanceService jwtIssuanceService;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private AuthService authService;

    private User candidateUserWithCpf(String email, String rawCpf) {
        User u = new User();
        u.setId(42L);
        u.setEmail(email);
        u.setTenantId(99L);
        u.setRole("USER");
        u.setPasswordHash("$2a$12$irrelevant");
        u.setCpf(rawCpf);
        u.setCreatedAt(OffsetDateTime.now());
        return u;
    }

    @Test
    @DisplayName("getCurrentUser — returns formatted CPF when User row carries it")
    void getCurrentUser_returnsFormattedCpf() {
        User user = candidateUserWithCpf("alice@example.com", "12345678909");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));

        UserInfoResponse response = authService.getCurrentUser("alice@example.com");

        assertThat(response.cpfRequired()).isFalse();
        assertThat(response.cpf()).isEqualTo("123.456.789-09");
    }

    @Test
    @DisplayName("getCurrentUser — returns null cpf and cpfRequired=true when User has no CPF")
    void getCurrentUser_nullCpfWhenMissing() {
        User user = candidateUserWithCpf("bob@example.com", null);
        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.of(user));

        UserInfoResponse response = authService.getCurrentUser("bob@example.com");

        assertThat(response.cpfRequired()).isTrue();
        assertThat(response.cpf()).isNull();
    }

    @Test
    @DisplayName("completeProfile — writes CPF to User row and surfaces formatted CPF on response")
    void completeProfile_setsCpfAndReturnsItFormatted() {
        User user = candidateUserWithCpf("carol@example.com", null);
        when(userRepository.findByEmail("carol@example.com")).thenReturn(Optional.of(user));
        when(userRepository.existsByCpfAcrossTenants("12345678909")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        UserInfoResponse response = authService.completeProfile(
                "carol@example.com",
                new CompleteProfileRequest("123.456.789-09")
        );

        // The User row was mutated with digits-only CPF — proves the
        // write path persists the canonical form (matches users.cpf
        // unique index expectations).
        assertThat(user.getCpf()).isEqualTo("12345678909");
        // The response carries the formatted CPF — the bug fix point.
        // Without this, /auth/me would still report cpfRequired=false
        // but the Profile editor had no way to know the canonical
        // formatted value to display.
        assertThat(response.cpfRequired()).isFalse();
        assertThat(response.cpf()).isEqualTo("123.456.789-09");
    }
}
