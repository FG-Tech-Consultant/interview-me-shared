package com.interviewme.security.oauth2;

import com.interviewme.model.OAuth2RefreshToken;
import com.interviewme.repository.OAuth2RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Separate Spring bean so the {@link Transactional}(REQUIRES_NEW) boundary
 * actually fires — self-invocation inside a single bean bypasses the proxy.
 *
 * <p>The reuse-detection side effect MUST commit even when the calling
 * verify path throws OAuth2InvalidGrantException and rolls back its
 * enclosing transaction (RFC 6819 §5.2.2.3 — without the family-kill, an
 * attacker with a stolen refresh token gets a clean error and tries again).
 */
@Component
@RequiredArgsConstructor
public class RefreshTokenFamilyKiller {

    private final OAuth2RefreshTokenRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void killForReuse(UUID familyId) {
        repository.revokeFamily(familyId, OffsetDateTime.now(),
            OAuth2RefreshToken.REASON_REUSE_DETECTED);
    }
}
