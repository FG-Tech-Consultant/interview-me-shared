package com.interviewme.auth;

import com.interviewme.model.User;
import com.interviewme.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Wave 26 (spec 018-google-oauth-signin) — extracted JWT issuance helper.
 *
 * <p>Centralises minting of the first-party HMAC JWT so that both the
 * email/password flow ({@code AuthService#login}, {@code AuthService#register})
 * and the Google OAuth2 success handler issue an identical token shape:
 * subject = email, claims = {tenantId, email}, signed via
 * {@link JwtService}.
 *
 * <p>Behaviour for the email/password flow is unchanged — {@code AuthService}
 * delegates here instead of calling {@link JwtService} directly.
 */
@Service
@RequiredArgsConstructor
public class JwtIssuanceService {

    private final JwtService jwtService;

    /**
     * Mint a first-party JWT for the given user. Same shape as the email/password
     * login response.
     */
    public String issueForUser(User user) {
        return jwtService.generateToken(user.getEmail(), user.getTenantId());
    }
}
