package com.interviewme.auth.google;

import com.interviewme.auth.JwtIssuanceService;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.core.AuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.RedirectStrategy;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.core.authority.AuthorityUtils.createAuthorityList;

/**
 * Wave 26 (spec 018) — verifies the success handler mints a JWT, redirects to
 * the bounce page with the JWT in a URL fragment, and routes correctly when
 * the principal is invalid.
 */
@ExtendWith(MockitoExtension.class)
class GoogleAuthenticationSuccessHandlerTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private JwtIssuanceService jwtIssuanceService;

    /** Spec 039 — consent audit collaborator (write is best-effort; mocked no-op here). */
    @Mock
    private ConsentAuditService consentAuditService;

    @InjectMocks
    private GoogleAuthenticationSuccessHandler handler;

    private OidcUser buildOidcUser(String email, String subject) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(IdTokenClaimNames.SUB, subject);
        claims.put("email", email);
        claims.put("email_verified", true);
        OidcIdToken idToken = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60), claims);
        return new DefaultOidcUser(createAuthorityList("ROLE_USER"), idToken);
    }

    @Test
    void buildCallbackUrl_includesTokenAndRoleAsFragment() {
        String url = GoogleAuthenticationSuccessHandler.buildCallbackUrl("abc.def.ghi", "USER");
        assertThat(url).startsWith("/interviewme-app/auth/google/callback#");
        assertThat(url).contains("token=abc.def.ghi");
        assertThat(url).contains("role=USER");
    }

    @Test
    void onAuthenticationSuccess_happyPath_redirectsWithJwtFragment() throws IOException, jakarta.servlet.ServletException {
        OidcUser oidcUser = buildOidcUser("alice@example.com", "sub-1");
        var auth = new UsernamePasswordAuthenticationToken(oidcUser, null, oidcUser.getAuthorities());

        User user = new User();
        user.setId(1L);
        user.setEmail("alice@example.com");
        user.setRole("USER");
        user.setTenantId(7L);
        user.setCreatedAt(OffsetDateTime.now());
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(jwtIssuanceService.issueForUser(user)).thenReturn("jwt-token-stub");

        RedirectStrategy redirectStrategy = mock(RedirectStrategy.class);
        handler.setRedirectStrategy(redirectStrategy);

        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);

        handler.onAuthenticationSuccess(req, resp, auth);

        ArgumentCaptor<String> targetCaptor = ArgumentCaptor.forClass(String.class);
        verify(redirectStrategy).sendRedirect(eq(req), eq(resp), targetCaptor.capture());
        String target = targetCaptor.getValue();
        assertThat(target).startsWith("/interviewme-app/auth/google/callback#");
        assertThat(target).contains("token=jwt-token-stub");
        assertThat(target).contains("role=USER");
    }

    @Test
    void onAuthenticationSuccess_userNotFound_redirectsToLoginError() throws IOException, jakarta.servlet.ServletException {
        OidcUser oidcUser = buildOidcUser("missing@example.com", "sub-2");
        var auth = new UsernamePasswordAuthenticationToken(oidcUser, null, oidcUser.getAuthorities());

        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        RedirectStrategy redirectStrategy = mock(RedirectStrategy.class);
        handler.setRedirectStrategy(redirectStrategy);

        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);

        handler.onAuthenticationSuccess(req, resp, auth);

        verify(redirectStrategy).sendRedirect(eq(req), eq(resp), eq("/interviewme-app/login?google_error=internal"));
    }

    @Test
    void onAuthenticationSuccess_principalNotOidcUser_redirectsToLoginError() throws IOException, jakarta.servlet.ServletException {
        var auth = new UsernamePasswordAuthenticationToken("not-an-oidc-user", null, List.of());

        RedirectStrategy redirectStrategy = mock(RedirectStrategy.class);
        handler.setRedirectStrategy(redirectStrategy);

        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse resp = mock(HttpServletResponse.class);

        handler.onAuthenticationSuccess(req, resp, auth);

        verify(redirectStrategy).sendRedirect(eq(req), eq(resp), eq("/interviewme-app/login?google_error=internal"));
    }

    @Test
    void failureHandler_mapsErrorCodes() {
        assertThat(GoogleAuthenticationFailureHandler.mapErrorCode(
            new OAuth2AuthenticationException(new OAuth2Error("email_not_verified"))))
            .isEqualTo("email_not_verified");
        assertThat(GoogleAuthenticationFailureHandler.mapErrorCode(
            new OAuth2AuthenticationException(new OAuth2Error("account_mismatch"))))
            .isEqualTo("account_mismatch");
        assertThat(GoogleAuthenticationFailureHandler.mapErrorCode(
            new OAuth2AuthenticationException(new OAuth2Error("access_denied"))))
            .isEqualTo("cancelled");
        assertThat(GoogleAuthenticationFailureHandler.mapErrorCode(
            new OAuth2AuthenticationException(new OAuth2Error("anything_else"))))
            .isEqualTo("internal");
    }
}
