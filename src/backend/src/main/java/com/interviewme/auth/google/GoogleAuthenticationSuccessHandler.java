package com.interviewme.auth.google;

import com.interviewme.auth.JwtIssuanceService;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Wave 26 (spec 018-google-oauth-signin) — on Google OIDC success:
 *
 * <ol>
 *   <li>Look up the internal {@link User} by email from the OidcUser principal.</li>
 *   <li>Mint a first-party HMAC JWT via {@link JwtIssuanceService}.</li>
 *   <li>Redirect to {@code /interviewme-app/auth/google/callback#token=...&role=...}
 *       — URL fragment so the JWT never appears in nginx access logs / referer.
 *       The frontend bounce page reads {@code window.location.hash} and stores
 *       the token in localStorage (matching the email/password flow).</li>
 * </ol>
 *
 * <p>The frontend bounce page handles the role-based redirect to
 * {@code /dashboard} (USER) or {@code /company/dashboard} (COMPANY_ADMIN).
 */
@Component
@Slf4j
public class GoogleAuthenticationSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private static final String CALLBACK_BASE = "/interviewme-app/auth/google/callback";
    private static final String LOGIN_ERROR = "/interviewme-app/login?google_error=internal";

    private final UserRepository userRepository;
    private final JwtIssuanceService jwtIssuanceService;
    private final ConsentAuditService consentAuditService;

    public GoogleAuthenticationSuccessHandler(UserRepository userRepository,
                                              JwtIssuanceService jwtIssuanceService,
                                              ConsentAuditService consentAuditService) {
        this.userRepository = userRepository;
        this.jwtIssuanceService = jwtIssuanceService;
        this.consentAuditService = consentAuditService;
    }

    @Override
    @Transactional(readOnly = true)
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        if (!(authentication.getPrincipal() instanceof OidcUser oidcUser)) {
            log.error("Google sign-in success handler: principal is not an OidcUser; redirecting to login error.");
            getRedirectStrategy().sendRedirect(request, response, LOGIN_ERROR);
            return;
        }

        String email = oidcUser.getEmail();
        if (email == null || email.isBlank()) {
            log.error("Google sign-in success handler: no email on OidcUser principal; redirecting to login error.");
            getRedirectStrategy().sendRedirect(request, response, LOGIN_ERROR);
            return;
        }

        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            log.error("Google sign-in success handler: user not found by email after OIDC resolution. " +
                "subject_hash={}", GoogleOAuth2UserService.hashSubject(oidcUser.getSubject()));
            getRedirectStrategy().sendRedirect(request, response, LOGIN_ERROR);
            return;
        }

        // Spec 039 — REGISTRATION consent for Google signups (click-through
        // implied consent; the register/login pages show the notice next to the
        // Google button). Idempotent per user inside ConsentAuditService, so repeat
        // logins don't duplicate the row. Best-effort — never breaks sign-in.
        try {
            consentAuditService.recordRegistrationConsent(email,
                resolveClientIp(request),
                request.getHeader("User-Agent"),
                request.getHeader("Accept-Language"),
                java.util.Map.of("method", "google_oauth"));
        } catch (Exception ex) {
            log.error("Google signup consent audit write failed: {}", ex.getMessage());
        }

        String token = jwtIssuanceService.issueForUser(user);
        String role = user.getRole();
        String targetUrl = buildCallbackUrl(token, role);

        log.info("Google sign-in success: tenant_id={} user_id={} subject_hash={} -> redirect bounce page",
            user.getTenantId(), user.getId(),
            GoogleOAuth2UserService.hashSubject(oidcUser.getSubject()));

        getRedirectStrategy().sendRedirect(request, response, targetUrl);
    }

    /** XFF first hop (nginx in front), fallback remote addr — same pattern as AuthController. */
    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }

    static String buildCallbackUrl(String token, String role) {
        // URL fragment carries the JWT — never reaches the server / referer.
        return CALLBACK_BASE
            + "#token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)
            + "&role=" + URLEncoder.encode(role == null ? "USER" : role, StandardCharsets.UTF_8);
    }
}
