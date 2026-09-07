package com.interviewme.security.oauth2;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory store of pending /oauth2/authorize requests, keyed by an opaque
 * authorize_id. The consent UI loads via authorize_id (instead of replaying
 * the full query string) so we don't echo unsanitized params back to the
 * browser. 10-minute TTL — long enough for a slow user, short enough to
 * bound memory.
 *
 * <p>Wave 25 lean: a single-instance memory map. When we go multi-replica
 * (Wave 26+), this becomes a Redis or DB-backed store. Single-replica DEV +
 * PROD today (one container per environment) → ConcurrentHashMap is fine.
 */
@Component
public class AuthorizeRequestStore {

    public static final long TTL_SECONDS = 600;

    private final Map<String, Pending> store = new ConcurrentHashMap<>();

    public String save(Pending pending) {
        String id = UUID.randomUUID().toString();
        store.put(id, pending);
        return id;
    }

    public Pending pop(String id) {
        if (id == null) {
            return null;
        }
        evictExpired();
        Pending pending = store.remove(id);
        if (pending == null) {
            return null;
        }
        if (Instant.now().isAfter(pending.expiresAt())) {
            return null;
        }
        return pending;
    }

    public Pending peek(String id) {
        if (id == null) {
            return null;
        }
        evictExpired();
        Pending pending = store.get(id);
        if (pending == null || Instant.now().isAfter(pending.expiresAt())) {
            return null;
        }
        return pending;
    }

    private void evictExpired() {
        Instant now = Instant.now();
        store.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
    }

    public record Pending(
        String clientId,
        String redirectUri,
        String scope,
        String state,
        String codeChallenge,
        String codeChallengeMethod,
        Instant expiresAt
    ) {
        public static Pending of(String clientId,
                                 String redirectUri,
                                 String scope,
                                 String state,
                                 String codeChallenge,
                                 String codeChallengeMethod) {
            return new Pending(clientId, redirectUri, scope, state, codeChallenge,
                codeChallengeMethod, Instant.now().plusSeconds(TTL_SECONDS));
        }
    }
}
