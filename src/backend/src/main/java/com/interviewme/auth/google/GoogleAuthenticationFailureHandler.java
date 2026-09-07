package com.interviewme.auth.google;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Wave 26 (spec 018-google-oauth-signin) — maps Google OAuth2 / OIDC errors
 * to {@code /login?google_error=...} so the frontend can surface a friendly
 * i18n alert.
 *
 * <p>Mapping (per spec ERROR-001..ERROR-004):
 * <ul>
 *   <li>{@code email_not_verified} → {@code email_not_verified}</li>
 *   <li>{@code account_mismatch}  → {@code account_mismatch}</li>
 *   <li>{@code access_denied} (user cancelled at consent) → {@code cancelled}</li>
 *   <li>everything else → {@code internal}</li>
 * </ul>
 */
@Component
@Slf4j
public class GoogleAuthenticationFailureHandler extends SimpleUrlAuthenticationFailureHandler {

    private static final String LOGIN_BASE = "/interviewme-app/login";

    @Override
    public void onAuthenticationFailure(HttpServletRequest request,
                                        HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        String code = mapErrorCode(exception);
        String target = LOGIN_BASE + "?google_error=" + code;
        log.warn("Google sign-in failed; redirecting to {} ({})", target, exception.getMessage());
        getRedirectStrategy().sendRedirect(request, response, target);
    }

    static String mapErrorCode(AuthenticationException exception) {
        if (exception instanceof OAuth2AuthenticationException oauth2) {
            String errorCode = oauth2.getError() != null ? oauth2.getError().getErrorCode() : null;
            if (errorCode == null) {
                return "internal";
            }
            return switch (errorCode) {
                case "email_not_verified" -> "email_not_verified";
                case "account_mismatch" -> "account_mismatch";
                case "access_denied" -> "cancelled";
                default -> "internal";
            };
        }
        return "internal";
    }
}
