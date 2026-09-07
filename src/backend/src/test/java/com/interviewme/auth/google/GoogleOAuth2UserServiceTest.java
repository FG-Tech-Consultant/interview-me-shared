package com.interviewme.auth.google;

import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 26 (spec 018) — unit tests for the 5-branch user-resolution logic in
 * {@link GoogleOAuth2UserService#resolveOrCreate}.
 */
@ExtendWith(MockitoExtension.class)
class GoogleOAuth2UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private TenantRepository tenantRepository;

    @InjectMocks
    private GoogleOAuth2UserService service;

    private final AtomicLong idCounter = new AtomicLong(1L);

    @BeforeEach
    void setUp() {
        // tenant.save and user.save echo back with a synthetic id.
    }

    private void mockTenantSave() {
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> {
            Tenant t = inv.getArgument(0);
            if (t.getId() == null) t.setId(idCounter.getAndIncrement());
            return t;
        });
    }

    private void mockUserSave() {
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(idCounter.getAndIncrement());
            return u;
        });
    }

    @Test
    void emailNotVerified_throws() {
        assertThatThrownBy(() -> service.resolveOrCreate("sub-1", "alice@example.com", false, "Alice"))
            .isInstanceOf(OAuth2AuthenticationException.class)
            .satisfies(e -> assertThat(((OAuth2AuthenticationException) e).getError().getErrorCode())
                .isEqualTo("email_not_verified"));

        verify(userRepository, never()).save(any());
        verify(tenantRepository, never()).save(any());
    }

    @Test
    void existingGoogleUser_returnsSameUser() {
        User existing = new User();
        existing.setId(42L);
        existing.setEmail("alice@example.com");
        existing.setTenantId(7L);
        existing.setGoogleSubjectId("sub-1");
        existing.setRole("USER");
        existing.setCreatedAt(OffsetDateTime.now());

        when(userRepository.findByGoogleSubjectId("sub-1")).thenReturn(Optional.of(existing));

        User result = service.resolveOrCreate("sub-1", "alice@example.com", true, "Alice");

        assertThat(result.getId()).isEqualTo(42L);
        verify(userRepository, never()).save(any());
        verify(tenantRepository, never()).save(any());
    }

    @Test
    void existingEmailUser_autoLinks() {
        User existing = new User();
        existing.setId(43L);
        existing.setEmail("bob@example.com");
        existing.setTenantId(8L);
        existing.setGoogleSubjectId(null);
        existing.setPasswordHash("hashed-pw");
        existing.setRole("USER");
        existing.setCreatedAt(OffsetDateTime.now());

        when(userRepository.findByGoogleSubjectId("sub-2")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.of(existing));
        mockUserSave();

        User result = service.resolveOrCreate("sub-2", "bob@example.com", true, "Bob");

        assertThat(result.getGoogleSubjectId()).isEqualTo("sub-2");
        assertThat(result.getId()).isEqualTo(43L);
        verify(userRepository, times(1)).save(existing);
        verify(tenantRepository, never()).save(any());
    }

    @Test
    void googleSubMismatch_throws() {
        User existing = new User();
        existing.setId(44L);
        existing.setEmail("carol@example.com");
        existing.setTenantId(9L);
        existing.setGoogleSubjectId("sub-original");

        when(userRepository.findByGoogleSubjectId("sub-other")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("carol@example.com")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.resolveOrCreate("sub-other", "carol@example.com", true, "Carol"))
            .isInstanceOf(OAuth2AuthenticationException.class)
            .satisfies(e -> assertThat(((OAuth2AuthenticationException) e).getError().getErrorCode())
                .isEqualTo("account_mismatch"));

        verify(userRepository, never()).save(any());
    }

    @Test
    void freshUser_createsTenantAndUser_withDefaults() {
        when(userRepository.findByGoogleSubjectId(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        when(tenantRepository.findByName(anyString())).thenReturn(Optional.empty());
        mockTenantSave();
        mockUserSave();

        User result = service.resolveOrCreate("sub-3", "dave@example.com", true, "Dave Smith");

        ArgumentCaptor<Tenant> tenantCaptor = ArgumentCaptor.forClass(Tenant.class);
        verify(tenantRepository).save(tenantCaptor.capture());
        assertThat(tenantCaptor.getValue().getName()).isEqualTo("Tenant of Dave Smith");

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertThat(saved.getEmail()).isEqualTo("dave@example.com");
        assertThat(saved.getPasswordHash()).isNull();
        assertThat(saved.getRole()).isEqualTo("USER");
        assertThat(saved.getSearchableByRecruiters()).isFalse();
        assertThat(saved.getGoogleSubjectId()).isEqualTo("sub-3");
        assertThat(result).isSameAs(saved);
    }

    @Test
    void tenantNameDisambiguation_appliesSuffix() {
        // Two existing tenants of "Tenant of John Smith" — third user gets "(3)".
        Tenant existing1 = new Tenant();
        existing1.setName("Tenant of John Smith");
        Tenant existing2 = new Tenant();
        existing2.setName("Tenant of John Smith (2)");

        when(userRepository.findByGoogleSubjectId(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        when(tenantRepository.findByName("Tenant of John Smith")).thenReturn(Optional.of(existing1));
        when(tenantRepository.findByName("Tenant of John Smith (2)")).thenReturn(Optional.of(existing2));
        when(tenantRepository.findByName("Tenant of John Smith (3)")).thenReturn(Optional.empty());
        mockTenantSave();
        mockUserSave();

        service.resolveOrCreate("sub-4", "john3@example.com", true, "John Smith");

        ArgumentCaptor<Tenant> tenantCaptor = ArgumentCaptor.forClass(Tenant.class);
        verify(tenantRepository).save(tenantCaptor.capture());
        assertThat(tenantCaptor.getValue().getName()).isEqualTo("Tenant of John Smith (3)");
    }

    @Test
    void freshUser_noName_fallsBackToEmailLocalPart() {
        when(userRepository.findByGoogleSubjectId(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        when(tenantRepository.findByName(anyString())).thenReturn(Optional.empty());
        mockTenantSave();
        mockUserSave();

        service.resolveOrCreate("sub-5", "anon@example.com", true, null);

        ArgumentCaptor<Tenant> tenantCaptor = ArgumentCaptor.forClass(Tenant.class);
        verify(tenantRepository).save(tenantCaptor.capture());
        assertThat(tenantCaptor.getValue().getName()).isEqualTo("Tenant of anon");
    }

    @Test
    void hashSubject_stable_and_truncated() {
        String hash = GoogleOAuth2UserService.hashSubject("sub-x");
        assertThat(hash).hasSize(16);
        // deterministic
        assertThat(GoogleOAuth2UserService.hashSubject("sub-x")).isEqualTo(hash);
        // doesn't leak the raw value
        assertThat(hash).doesNotContain("sub-x");
    }
}
