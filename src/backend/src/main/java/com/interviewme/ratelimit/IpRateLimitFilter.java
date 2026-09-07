package com.interviewme.ratelimit;

import com.interviewme.security.OAuth2Principal;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — token-bucket rate-limit
 * filter on token-burning endpoints (public job-fit chat, public
 * application chat, public profile chat) and the OAuth2 public-API
 * surface ({@code /api/public/v1/**}).
 *
 * <p>Scope (a request matches when its URI starts with one of):
 * <ul>
 *   <li>{@code /api/public/jobs/}* — covers
 *       {@code /chat}, {@code /apply/chat}, {@code /apply/linkedin},
 *       {@code /leave-contact}</li>
 *   <li>{@code /api/public/chat/}* — public profile / company chat</li>
 *   <li>{@code /api/public/v1/}* — OAuth2-protected public API</li>
 * </ul>
 * GET on {@code /api/public/jobs/{slug}} (read-only job snapshot) is NOT
 * rate-limited by this filter — see {@link #shouldNotFilter}.
 *
 * <p>Bucket key: {@code (tenantId, clientIp, authed)}. {@code tenantId}
 * is null for anonymous chat — IP is the only fence. For OAuth2 calls
 * the tenant claim from the JWT scopes the bucket per-tenant, so a
 * single noisy tenant cannot drain another tenant's budget. The
 * {@code authed} dimension lets us hand authenticated sessions a higher
 * cap (default 120 RPM) than anonymous traffic (default 30 RPM).
 *
 * <p>On bucket exhausted: 429 + {@code Retry-After} (seconds-to-refill)
 * + {@code X-RateLimit-{Limit,Remaining,Reset}} headers + a JSON body
 * with {@code code: "rate_limited"} so the SPA can localize the toast.
 *
 * <p>The filter MUST never fail an in-flight request — Bucket4j is
 * in-memory and infallible, but a future Redis cutover could throw.
 * On any unexpected exception the filter logs at WARN and lets the
 * request through (fail-open, per spec 020 R-5).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class IpRateLimitFilter extends OncePerRequestFilter {

    /** URI prefixes this filter guards. */
    private static final String[] PROTECTED_PREFIXES = {
        "/api/public/jobs/",
        "/api/public/chat/",
        "/api/public/v1/",
        // Spec 039 security review — unauthenticated forget-me writes audit rows;
        // IP-fence it so the append-only consent_record table can't be flooded.
        "/api/public/legal/"
    };

    /**
     * GET on {@code /api/public/jobs/{slug}} reads cached metadata —
     * not a token burner. Skip plain GETs on the jobs surface so SEO
     * crawlers and the SPA's job page itself don't get rate-limited.
     * POSTs (chat, apply, leave-contact) and the {@code v1/} OAuth2
     * surface still apply.
     */
    private static final String JOBS_PREFIX = "/api/public/jobs/";

    private final RateLimitConfigProperties properties;
    private final RateLimitBucketResolver bucketResolver;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        String uri = request.getRequestURI();
        if (uri == null) {
            return true;
        }
        boolean inScope = false;
        for (String prefix : PROTECTED_PREFIXES) {
            if (uri.startsWith(prefix)) {
                inScope = true;
                break;
            }
        }
        if (!inScope) {
            return true;
        }
        // Read-only job snapshot under /api/public/jobs/{slug} — skip.
        // POSTs (chat, apply, leave-contact) still match.
        if (uri.startsWith(JOBS_PREFIX) && "GET".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        return false;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain chain) throws ServletException, IOException {
        try {
            Long tenantId = extractTenantId();
            boolean authed = tenantId != null;
            String ip = extractClientIp(request);

            Bucket bucket = bucketResolver.resolve(tenantId, ip, authed);
            ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);

            int rpm = bucketResolver.effectiveRpm(tenantId, authed);
            response.setHeader("X-RateLimit-Limit", String.valueOf(rpm));
            response.setHeader("X-RateLimit-Remaining",
                String.valueOf(Math.max(0L, probe.getRemainingTokens())));
            // Reset = epoch seconds when the bucket can next serve a token.
            long resetEpochSeconds = (System.currentTimeMillis() / 1000L)
                + Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            response.setHeader("X-RateLimit-Reset", String.valueOf(resetEpochSeconds));

            if (probe.isConsumed()) {
                chain.doFilter(request, response);
                return;
            }

            // Bucket drained — emit 429.
            long retryAfterSeconds = Math.max(1L,
                TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            String body = "{\"status\":429,\"error\":\"Too Many Requests\","
                + "\"code\":\"rate_limited\","
                + "\"message\":\"Rate limit exceeded. Please retry after "
                + retryAfterSeconds + " second(s).\","
                + "\"retryAfter\":" + retryAfterSeconds + "}";
            response.getWriter().write(body);

            log.info("rate_limited path={} tenantId={} ip={} retryAfter={}",
                request.getRequestURI(), tenantId, ip, retryAfterSeconds);
        } catch (RuntimeException e) {
            // Fail-open per spec 020 R-5 — better to keep the API
            // available than deny 100% of integrators on a filter bug.
            log.warn("rate-limit filter error path={} cause={} — allowing request through",
                request.getRequestURI(),
                e.getClass().getSimpleName() + ": " + e.getMessage());
            chain.doFilter(request, response);
        }
    }

    private static Long extractTenantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            return OAuth2Principal.from(jwt).tenantId();
        }
        return null;
    }

    /**
     * Match {@code Oauth2AuditFilter#extractClientIp}: honor
     * {@code X-Forwarded-For} (set by the nginx gateway), take the
     * first hop, fall back to {@code getRemoteAddr()}.
     */
    static String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        String remote = request.getRemoteAddr();
        return remote == null ? "unknown" : remote;
    }

    /** Test hook — duration of a 60s window. Unused at runtime. */
    static Duration windowDuration() {
        return Duration.ofMinutes(1);
    }
}
