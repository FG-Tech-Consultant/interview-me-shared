package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.model.OAuth2RefreshToken;
import com.interviewme.repository.OAuth2RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Refresh-token issuance + rotation + reuse-detection (RFC 6819 §5.2.2.3,
 * OAuth 2.0 BCP §4.13). Refresh tokens are HASHED (SHA-256 base64url),
 * never encrypted (one-way; we never need to recover them, only verify).
 *
 * <p>Wave 25 lean: refresh TTL = 30 days (Q1 lean), no sliding-window.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshTokenService {

    public static final long REFRESH_TOKEN_TTL_DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OAuth2RefreshTokenRepository repository;
    private final RefreshTokenFamilyKiller familyKiller;

    public record IssuedRefreshToken(String plaintext, OAuth2RefreshToken record) {}

    /** Issues a new refresh token with a fresh family_id. */
    @Transactional
    public IssuedRefreshToken issue(Long tenantId, Long userId, String clientId, String scopes) {
        return persistNew(tenantId, userId, clientId, scopes, UUID.randomUUID(), null);
    }

    /**
     * Atomic verify+rotate. Returns a new refresh token paired with the
     * updated metadata. Reuse-detection: if the presented token was already
     * rotated, the entire family is killed and an exception is thrown.
     */
    @Transactional
    public IssuedRefreshToken rotate(String presentedPlaintext, String expectedClientId) {
        OAuth2RefreshToken row = lookupAndVerify(presentedPlaintext, expectedClientId);
        OffsetDateTime now = OffsetDateTime.now();
        row.setRevokedAt(now);
        row.setRevokedReason(OAuth2RefreshToken.REASON_ROTATED);
        repository.save(row);

        return persistNew(
            row.getTenantId(),
            row.getUserId(),
            row.getClientId(),
            row.getScopes(),
            row.getFamilyId(),
            row.getTokenHash()
        );
    }

    /**
     * Looks up and verifies a refresh token. Reuse-detection: if the row
     * exists but was already rotated, kill the entire family.
     */
    @Transactional
    public OAuth2RefreshToken lookupAndVerify(String presentedPlaintext, String expectedClientId) {
        if (presentedPlaintext == null || presentedPlaintext.isBlank()) {
            throw new OAuth2InvalidGrantException("refresh_token is required");
        }
        String hash = hash(presentedPlaintext);
        Optional<OAuth2RefreshToken> rowOpt = repository.findByTokenHash(hash);
        if (rowOpt.isEmpty()) {
            throw new OAuth2InvalidGrantException("refresh_token not recognized");
        }
        OAuth2RefreshToken row = rowOpt.get();

        if (expectedClientId != null && !expectedClientId.equals(row.getClientId())) {
            throw new OAuth2InvalidGrantException("refresh_token does not match client_id");
        }

        if (row.getRevokedAt() != null) {
            // Already revoked. If reason is "rotated" → REUSE DETECTED → kill family.
            // The throw below rolls back the enclosing TX, so the family-revoke
            // side effect must commit independently in REQUIRES_NEW.
            if (row.wasRotated()) {
                log.warn("Refresh token reuse detected for family={} client={} user={} — revoking entire family",
                    row.getFamilyId(), row.getClientId(), row.getUserId());
                familyKiller.killForReuse(row.getFamilyId());
            }
            throw new OAuth2InvalidGrantException("refresh_token has been revoked");
        }
        if (row.getExpiresAt().isBefore(OffsetDateTime.now())) {
            throw new OAuth2InvalidGrantException("refresh_token expired");
        }
        return row;
    }

    /** Revokes the entire family of a given token (for explicit /oauth2/revoke). */
    @Transactional
    public void revokeFamily(UUID familyId, String reason) {
        repository.revokeFamily(familyId, OffsetDateTime.now(), reason);
    }

    /** Revokes all refresh tokens issued to a given user+client (for granted-clients DELETE). */
    @Transactional
    public int revokeByUserAndClient(Long userId, String clientId) {
        return repository.revokeAllForUserAndClient(
            userId,
            clientId,
            OffsetDateTime.now(),
            OAuth2RefreshToken.REASON_USER_REVOKED);
    }

    /** Revokes a single refresh token by its plaintext value (for /oauth2/revoke). Returns true if found. */
    @Transactional
    public boolean revokeByPlaintext(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return false;
        }
        Optional<OAuth2RefreshToken> rowOpt = repository.findByTokenHash(hash(plaintext));
        if (rowOpt.isEmpty()) {
            return false;
        }
        OAuth2RefreshToken row = rowOpt.get();
        if (row.getRevokedAt() == null) {
            row.setRevokedAt(OffsetDateTime.now());
            row.setRevokedReason(OAuth2RefreshToken.REASON_USER_REVOKED);
            repository.save(row);
        }
        return true;
    }

    public String hash(String plaintext) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private IssuedRefreshToken persistNew(Long tenantId, Long userId, String clientId,
                                          String scopes, UUID familyId, String parentTokenHash) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String plaintext = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String tokenHash = hash(plaintext);

        OAuth2RefreshToken row = new OAuth2RefreshToken();
        row.setTokenHash(tokenHash);
        row.setFamilyId(familyId);
        row.setParentTokenHash(parentTokenHash);
        row.setTenantId(tenantId);
        row.setUserId(userId);
        row.setClientId(clientId);
        row.setScopes(scopes);
        OffsetDateTime now = OffsetDateTime.now();
        row.setIssuedAt(now);
        row.setExpiresAt(now.plusDays(REFRESH_TOKEN_TTL_DAYS));
        OAuth2RefreshToken saved = repository.save(row);
        return new IssuedRefreshToken(plaintext, saved);
    }
}
