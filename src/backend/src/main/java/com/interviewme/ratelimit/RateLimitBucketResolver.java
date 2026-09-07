package com.interviewme.ratelimit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — resolves and caches
 * Bucket4j {@link Bucket} instances keyed by composite identity
 * ({@code (tenant?, ip, authed)} or, for the unauthenticated path,
 * just IP). The bucket sizing comes from
 * {@link RateLimitConfigProperties} or, when present, a per-tenant
 * override row in {@link ApiRateLimitConfig}.
 *
 * <p>Caffeine is used as the local cache — same library Wave 31's
 * SalarySuggestionService already pulls in. TTL is 5 minutes so admin
 * tunes (direct SQL on {@code api_rate_limit_config} in v1) propagate
 * within that window without restart. The cache is sized to bound
 * memory at ~20k distinct keys (≈ 5 MB).
 *
 * <p>Phase 2 ships in-memory only — Redis-backed proxy-manager swap is
 * the documented cutover trigger ("2nd app replica deploys OR a single
 * tenant sustains &gt; 50 RPS for 10 minutes"). When that wave ships,
 * only the bucket-construction lambda inside {@link #resolve} flips
 * from {@code Bucket.builder()} to a {@code ProxyManager.builder()};
 * everything else stays the same.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RateLimitBucketResolver {

    /** Cache key prefix when no tenant context is available. */
    static final String ANON_KEY = "anon";

    private final RateLimitConfigProperties properties;
    private final ApiRateLimitConfigRepository overrideRepository;

    private final Cache<String, Bucket> bucketCache = Caffeine.newBuilder()
        .maximumSize(20_000)
        .expireAfterWrite(Duration.ofMinutes(5))
        .build();

    /**
     * Look up (or build + cache) the {@link Bucket} that fences this
     * caller. The cache key is composite — same identity fingerprint
     * shares a bucket, distinct identity gets its own.
     *
     * @param tenantId nullable; when present, scopes bucket per-tenant
     *                 so a noisy tenant cannot exhaust another tenant's budget
     * @param ip       client IP from {@code X-Forwarded-For} or
     *                 {@link jakarta.servlet.http.HttpServletRequest#getRemoteAddr()};
     *                 never null, never empty (caller normalizes)
     * @param authed   true when the request carries valid auth
     */
    public Bucket resolve(Long tenantId, String ip, boolean authed) {
        String key = buildKey(tenantId, ip, authed);
        return bucketCache.get(key, k -> buildBucket(tenantId, authed));
    }

    /**
     * Test / admin hook — drop a single tenant's cached buckets so a
     * fresh override row picks up before the 5 min TTL expires.
     */
    public void invalidateTenant(Long tenantId) {
        // Caffeine doesn't expose key-prefix invalidation; iterate the
        // small key space (capped at 20k) and drop matches. Cheap given
        // the bound and called rarely (admin tune path only).
        String prefix = (tenantId == null ? ANON_KEY : tenantId.toString()) + ":";
        bucketCache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
    }

    /** Drop ALL buckets — used by tests for isolation across cases. */
    public void invalidateAll() {
        bucketCache.invalidateAll();
    }

    private String buildKey(Long tenantId, String ip, boolean authed) {
        StringBuilder sb = new StringBuilder(48);
        sb.append(tenantId == null ? ANON_KEY : tenantId);
        sb.append(':').append(ip == null ? "noip" : ip);
        sb.append(':').append(authed ? 'A' : 'U');
        return sb.toString();
    }

    private Bucket buildBucket(Long tenantId, boolean authed) {
        int rpm = effectiveRpm(tenantId, authed);
        Bandwidth limit = Bandwidth.classic(
            rpm,
            Refill.intervally(rpm, Duration.ofMinutes(1)));
        return Bucket.builder().addLimit(limit).build();
    }

    /**
     * Resolve the effective tokens-per-minute for a given tenant +
     * auth-state. Per-tenant override beats platform default; null
     * columns fall through.
     */
    int effectiveRpm(Long tenantId, boolean authed) {
        Integer override = null;
        if (tenantId != null) {
            try {
                override = overrideRepository.findByTenantId(tenantId)
                    .map(cfg -> authed ? cfg.getTokensPerMinuteAuthed() : cfg.getTokensPerMinute())
                    .orElse(null);
            } catch (Exception e) {
                // Best-effort lookup — DB hiccup must not block the
                // request. Log + fall through to defaults.
                log.warn("rate-limit override lookup failed tenantId={} cause={}",
                    tenantId, e.getClass().getSimpleName());
            }
        }
        if (override != null && override > 0) {
            return override;
        }
        return authed
            ? properties.getChatTokensPerMinuteAuthed()
            : properties.getChatTokensPerMinute();
    }
}
