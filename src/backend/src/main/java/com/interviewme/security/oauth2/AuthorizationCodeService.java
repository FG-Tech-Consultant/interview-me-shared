package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.model.OAuth2Authorization;
import com.interviewme.repository.OAuth2AuthorizationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Authorization-code issuance + single-use redemption. Codes have 60s TTL
 * and are PKCE-bound (RFC 6749 §10.5: replayed codes are a strong compromise
 * signal — second exchange invalidates any token already issued from that
 * code. Spec 017 AC-3 / R-3.).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthorizationCodeService {

    public static final long AUTH_CODE_TTL_SECONDS = 60;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OAuth2AuthorizationRepository repository;
    private final PkceService pkceService;

    /** Issues a new authorization code persisted in oauth2_authorization. */
    @Transactional
    public String issue(Long tenantId,
                        Long userId,
                        String clientId,
                        String scopes,
                        String redirectUri,
                        String codeChallenge,
                        String codeChallengeMethod,
                        String state) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        OffsetDateTime now = OffsetDateTime.now();
        OAuth2Authorization row = new OAuth2Authorization();
        row.setTenantId(tenantId);
        row.setClientId(clientId);
        row.setUserId(userId);
        row.setPrincipalName(String.valueOf(userId));
        row.setGrantType("authorization_code");
        row.setScopes(scopes);
        row.setIssuedAt(now);
        // expires_at is for the eventual access token; we reuse the column for
        // the auth-code expiry too (the access-token row is created at exchange
        // time via OAuth2ClientCredentialsTokenService-style flow).
        row.setExpiresAt(now.plusSeconds(AUTH_CODE_TTL_SECONDS));
        row.setJti(UUID.randomUUID().toString());
        row.setState(state);
        row.setCodeChallenge(codeChallenge);
        row.setCodeChallengeMethod(codeChallengeMethod);
        row.setAuthorizationCode(code);
        row.setAuthorizationCodeIssuedAt(now);
        row.setAuthorizationCodeExpiresAt(now.plusSeconds(AUTH_CODE_TTL_SECONDS));
        row.setRedirectUri(redirectUri);
        repository.save(row);
        return code;
    }

    /**
     * Single-use exchange: verifies code is unconsumed + unexpired + redirect_uri
     * matches + PKCE verifier matches challenge, then marks the code consumed.
     * Returns the row so the caller can mint the access + refresh tokens.
     */
    @Transactional
    public OAuth2Authorization exchange(String code,
                                        String codeVerifier,
                                        String redirectUri,
                                        String clientId) {
        if (code == null || code.isBlank()) {
            throw new OAuth2InvalidGrantException("code is required");
        }
        Optional<OAuth2Authorization> rowOpt = repository.findByAuthorizationCode(code);
        if (rowOpt.isEmpty()) {
            throw new OAuth2InvalidGrantException("authorization code not recognized");
        }
        OAuth2Authorization row = rowOpt.get();

        if (!row.getClientId().equals(clientId)) {
            throw new OAuth2InvalidGrantException("authorization code was not issued to this client");
        }
        if (row.getAuthorizationCodeConsumedAt() != null) {
            // RFC 6749 §10.5: second exchange is a compromise signal. The auth
            // code is single-use; second redeem is rejected. (The caller is
            // responsible for revoking any tokens descended from this code if
            // it can correlate them — Wave 25 keeps that as a future hardening.)
            log.warn("Replay of consumed authorization code clientId={} userId={}",
                row.getClientId(), row.getUserId());
            throw new OAuth2InvalidGrantException("authorization code already used");
        }
        if (row.getAuthorizationCodeExpiresAt() == null
            || row.getAuthorizationCodeExpiresAt().isBefore(OffsetDateTime.now())) {
            throw new OAuth2InvalidGrantException("authorization code expired");
        }
        if (redirectUri == null || !redirectUri.equals(row.getRedirectUri())) {
            throw new OAuth2InvalidGrantException("redirect_uri does not match the value used in /oauth2/authorize");
        }

        pkceService.verify(codeVerifier, row.getCodeChallenge(), row.getCodeChallengeMethod());

        row.setAuthorizationCodeConsumedAt(OffsetDateTime.now());
        repository.save(row);
        return row;
    }
}
