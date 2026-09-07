package com.interviewme.security.oauth2;

import com.interviewme.dto.oauth.OAuth2TokenResponse;
import com.interviewme.security.jwk.DatabaseJwkSource;
import com.nimbusds.jose.jwk.RSAKey;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Issues access + refresh tokens for user-delegated grants
 * (authorization_code + PKCE, refresh_token rotation). The access token
 * carries user_id/tenant_id/client_id/scope claims; the refresh token is
 * persisted via {@link RefreshTokenService} (hashed, never plaintext).
 *
 * <p>Mirrors {@code OAuth2ClientCredentialsTokenService} for the
 * client_credentials grant — same JwtEncoder bean, same active kid binding.
 */
@Service
@RequiredArgsConstructor
public class UserDelegatedTokenService {

    public static final long ACCESS_TOKEN_TTL_SECONDS = 3600;

    private final JwtEncoder jwtEncoder;
    private final DatabaseJwkSource jwkSource;
    private final RefreshTokenService refreshTokenService;

    @Value("${interviewme.oauth2.issuer:https://dev-apps.fhgomes.com/interviewme-app}")
    private String issuer;

    /** Issues an access + refresh token pair for an authorization_code exchange. */
    @Transactional
    public Issued issueForAuthorizationCode(Long tenantId, Long userId, String clientId, String scope) {
        String access = signAccess(tenantId, userId, clientId, scope);
        RefreshTokenService.IssuedRefreshToken refresh = refreshTokenService.issue(
            tenantId, userId, clientId, scope);
        return new Issued(access, refresh.plaintext(), scope);
    }

    /**
     * Rotates an existing refresh token: revokes the presented one, issues a
     * new refresh token + access token. Reuse-detection lives in
     * {@link RefreshTokenService#rotate}.
     */
    @Transactional
    public Issued rotateRefresh(String presentedRefresh, String clientId) {
        RefreshTokenService.IssuedRefreshToken rotated = refreshTokenService.rotate(presentedRefresh, clientId);
        String access = signAccess(
            rotated.record().getTenantId(),
            rotated.record().getUserId(),
            rotated.record().getClientId(),
            rotated.record().getScopes());
        return new Issued(access, rotated.plaintext(), rotated.record().getScopes());
    }

    private String signAccess(Long tenantId, Long userId, String clientId, String scope) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer(issuer)
            .subject("user:" + userId)
            .audience(List.of("api"))
            .issuedAt(now)
            .expiresAt(now.plusSeconds(ACCESS_TOKEN_TTL_SECONDS))
            .id(UUID.randomUUID().toString())
            .claim("client_id", clientId)
            .claim("tenant_id", tenantId)
            .claim("user_id", userId)
            .claim("scope", scope)
            .build();
        RSAKey active = jwkSource.activeSigningKey();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
            .keyId(active.getKeyID())
            .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public OAuth2TokenResponse toResponse(Issued issued) {
        return new OAuth2TokenResponse(
            issued.accessToken(),
            "Bearer",
            ACCESS_TOKEN_TTL_SECONDS,
            issued.scope(),
            issued.refreshToken());
    }

    public record Issued(String accessToken, String refreshToken, String scope) {}
}
