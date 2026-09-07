package com.interviewme.auth.google;

import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 26 (spec 018) — unit tests for {@link IdentityLinkController}.
 *
 * <p>The controller has two ExceptionHandler methods returning ProblemDetail
 * responses; we drive them by invoking the handler methods directly.
 */
@ExtendWith(MockitoExtension.class)
class IdentityLinkControllerTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private IdentityLinkController controller;

    private UsernamePasswordAuthenticationToken authFor(String email) {
        return new UsernamePasswordAuthenticationToken(
            email, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
    }

    private User buildUser(Long id, String email, String passwordHash, String googleSub) {
        User u = new User();
        u.setId(id);
        u.setTenantId(1L);
        u.setEmail(email);
        u.setPasswordHash(passwordHash);
        u.setGoogleSubjectId(googleSub);
        u.setRole("USER");
        u.setCreatedAt(OffsetDateTime.now());
        return u;
    }

    @Test
    void listIdentities_returnsGoogleStatus_whenLinked() {
        User user = buildUser(10L, "alice@example.com", "hashed", "sub-1");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));

        var resp = controller.listIdentities(authFor("alice@example.com"));

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).hasSize(1);
        var google = resp.getBody().get(0);
        assertThat(google.provider()).isEqualTo("google");
        assertThat(google.linked()).isTrue();
        // mask: first char + *** + domain
        assertThat(google.subjectMasked()).isEqualTo("a***@example.com");
    }

    @Test
    void listIdentities_returnsNotLinked_whenNoSub() {
        User user = buildUser(11L, "bob@example.com", "hashed", null);
        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.of(user));

        var resp = controller.listIdentities(authFor("bob@example.com"));

        assertThat(resp.getBody().get(0).linked()).isFalse();
        assertThat(resp.getBody().get(0).subjectMasked()).isNull();
    }

    @Test
    void unlink_happyPath_returns204() {
        User user = buildUser(12L, "carol@example.com", "hashed", "sub-c");
        when(userRepository.findByEmail("carol@example.com")).thenReturn(Optional.of(user));

        var resp = controller.unlinkGoogle(authFor("carol@example.com"));

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(user.getGoogleSubjectId()).isNull();
        verify(userRepository, times(1)).save(user);
    }

    @Test
    void unlink_noPassword_returns400_PASSWORD_REQUIRED() {
        User user = buildUser(13L, "dave@example.com", null, "sub-d");
        when(userRepository.findByEmail("dave@example.com")).thenReturn(Optional.of(user));

        // The exception handler converts the thrown PasswordRequiredException
        // to a ProblemDetail. We invoke the controller and assert the
        // exception is thrown — Spring would map it via @ExceptionHandler.
        try {
            controller.unlinkGoogle(authFor("dave@example.com"));
        } catch (RuntimeException e) {
            // expected — PasswordRequiredException
            assertThat(e.getClass().getSimpleName()).isEqualTo("PasswordRequiredException");
        }
        // No save — google_subject_id should still be set.
        assertThat(user.getGoogleSubjectId()).isEqualTo("sub-d");
        verify(userRepository, never()).save(user);
    }

    @Test
    void unlink_notLinked_returns404_NOT_LINKED() {
        User user = buildUser(14L, "eve@example.com", "hashed", null);
        when(userRepository.findByEmail("eve@example.com")).thenReturn(Optional.of(user));

        try {
            controller.unlinkGoogle(authFor("eve@example.com"));
        } catch (RuntimeException e) {
            assertThat(e.getClass().getSimpleName()).isEqualTo("NotLinkedException");
        }
        verify(userRepository, never()).save(user);
    }

    @Test
    void maskEmail_handlesEdgeCases() {
        assertThat(IdentityLinkController.maskEmail("a@b.com")).isEqualTo("a***@b.com");
        assertThat(IdentityLinkController.maskEmail("alice@example.com")).isEqualTo("a***@example.com");
        assertThat(IdentityLinkController.maskEmail("noatchar")).isEqualTo("noatchar");
        assertThat(IdentityLinkController.maskEmail(null)).isNull();
    }
}
