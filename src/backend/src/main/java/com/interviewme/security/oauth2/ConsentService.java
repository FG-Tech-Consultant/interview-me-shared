package com.interviewme.security.oauth2;

import com.interviewme.model.OAuth2AuthorizationConsent;
import com.interviewme.repository.OAuth2AuthorizationConsentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * User-consent persistence keyed by (user_id, client_id). UNIQUE constraint
 * forces UPSERT semantics — a re-grant with a wider scope replaces the row.
 *
 * <p>Spec 017 R-6: auto-grant only when requested ⊆ previously-granted.
 */
@Service
@RequiredArgsConstructor
public class ConsentService {

    private final OAuth2AuthorizationConsentRepository repository;

    @Transactional(readOnly = true)
    public Optional<OAuth2AuthorizationConsent> findActive(Long userId, String clientId) {
        return repository.findByUserIdAndClientId(userId, clientId)
            .filter(c -> c.getRevokedAt() == null)
            .filter(c -> c.getExpiresAt() == null || c.getExpiresAt().isAfter(OffsetDateTime.now()));
    }

    /** Returns true iff the user has previously consented and the requested scopes are a subset of granted. */
    @Transactional(readOnly = true)
    public boolean hasSufficientConsent(Long userId, String clientId, String requestedScopes) {
        Optional<OAuth2AuthorizationConsent> consentOpt = findActive(userId, clientId);
        if (consentOpt.isEmpty()) {
            return false;
        }
        Set<String> requested = parseScopes(requestedScopes);
        Set<String> granted = parseScopes(consentOpt.get().getScopes());
        return granted.containsAll(requested);
    }

    /** Records consent. expiresAt non-null when "Remember for 30 days" is checked (Q2 lean). */
    @Transactional
    public OAuth2AuthorizationConsent record(Long userId, Long tenantId, String clientId,
                                              String scopes, boolean remember30Days) {
        OAuth2AuthorizationConsent consent = repository.findByUserIdAndClientId(userId, clientId)
            .orElseGet(OAuth2AuthorizationConsent::new);
        consent.setUserId(userId);
        consent.setTenantId(tenantId);
        consent.setClientId(clientId);
        consent.setScopes(scopes);
        OffsetDateTime now = OffsetDateTime.now();
        consent.setGrantedAt(now);
        if (consent.getCreatedAt() == null) {
            consent.setCreatedAt(now);
        }
        consent.setRevokedAt(null);
        consent.setExpiresAt(remember30Days ? now.plusDays(30) : null);
        return repository.save(consent);
    }

    @Transactional
    public void revoke(Long userId, String clientId) {
        repository.findByUserIdAndClientId(userId, clientId).ifPresent(c -> {
            c.setRevokedAt(OffsetDateTime.now());
            repository.save(c);
        });
    }

    private Set<String> parseScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return new TreeSet<>();
        }
        return new TreeSet<>(Arrays.asList(raw.trim().split("\\s+")));
    }
}
