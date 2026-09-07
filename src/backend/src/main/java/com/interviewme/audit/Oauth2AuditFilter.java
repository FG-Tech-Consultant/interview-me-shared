package com.interviewme.audit;

import com.interviewme.security.OAuth2Principal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — observe-only audit filter for the
 * public-API surface.
 *
 * <p>Wired into {@code publicApiSecurityFilterChain} (Order(1)) after
 * {@link com.interviewme.security.OAuth2TenantContextFilter} so the
 * tenant claim has already populated {@code SecurityContext}. Matches
 * only {@code /api/public/v1/*}; the OAuth2 token / revoke / JWKS
 * endpoints are intentionally NOT audited here (they're already
 * audited via {@code OAuth2Authorization} bookkeeping in Wave 21).
 *
 * <p>Behavior:
 * <ol>
 *   <li>Capture {@code start = System.currentTimeMillis()}.</li>
 *   <li>{@code chain.doFilter}.</li>
 *   <li>On the way out — extract tenant + client + user from the JWT
 *       (skip if no tenant claim — unauth public endpoints like
 *       {@code GET /companies/{slug}} aren't audited in Phase 1 to
 *       avoid noise; hooked up in Phase 2 with a sentinel tenant).</li>
 *   <li>Build {@link Oauth2AuditLog}, redact query string via
 *       {@link QueryStringRedactor}, hand to
 *       {@link Oauth2AuditLogService#writeAsync(Oauth2AuditLog)}.</li>
 * </ol>
 *
 * <p>The filter must NEVER fail the request — every code path is
 * wrapped in try/catch and the audit-side error is logged at WARN.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class Oauth2AuditFilter extends OncePerRequestFilter {

    /**
     * Path prefix this filter audits. Match is a startsWith because
     * the public-API surface owns every {@code /api/public/v1/*} URL
     * (including future MCP catalog endpoints under that root).
     */
    private static final String AUDITED_PREFIX = "/api/public/v1/";

    private static final int MAX_PATH_LENGTH = 500;
    private static final int MAX_USER_AGENT_LENGTH = 255;
    private static final int MAX_IP_LENGTH = 45;

    private final Oauth2AuditLogService auditLogService;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        // Only audit the public-API URL family. Anything else (token,
        // revoke, JWKS, first-party /api/v1) is out of scope for Phase 1.
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith(AUDITED_PREFIX);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            try {
                writeAuditEntry(request, response, startNanos);
            } catch (Exception e) {
                // The audit pipeline must NEVER fail the response.
                // writeAsync already log+swallows; this catches any
                // synchronous build-the-row exception (e.g. NPE on a
                // weird header).
                log.warn("oauth2 audit filter post-processing failed path={} cause={}",
                    safeUri(request),
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
    }

    private void writeAuditEntry(
            HttpServletRequest request,
            HttpServletResponse response,
            long startNanos) {
        Long tenantId = null;
        Long userId = null;
        String clientId = null;

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            OAuth2Principal principal = OAuth2Principal.from(jwt);
            tenantId = principal.tenantId();
            userId = principal.userId();
            clientId = principal.clientId();
        }

        // Phase 1: skip rows where the tenant claim is absent — the
        // public unauth endpoints (e.g. /companies/{slug}) would
        // otherwise dominate the table with tenant=null noise. Phase 2
        // brings them in with a sentinel tenant or a side table.
        if (tenantId == null) {
            return;
        }

        int latencyMs = (int) Math.min(
            Integer.MAX_VALUE,
            (System.nanoTime() - startNanos) / 1_000_000L);

        Oauth2AuditLog row = Oauth2AuditLog.builder()
            .tenantId(tenantId)
            .clientId(clientId)
            .userId(userId)
            .method(safeMethod(request.getMethod()))
            .path(safePath(request.getRequestURI()))
            .queryString(QueryStringRedactor.redact(request.getQueryString()))
            .status((short) response.getStatus())
            .latencyMs(latencyMs)
            .ip(safeIp(extractClientIp(request)))
            .userAgent(safeUserAgent(request.getHeader("User-Agent")))
            .requestAt(OffsetDateTime.now())
            .build();

        auditLogService.writeAsync(row);
    }

    private static String safeMethod(String method) {
        if (method == null) {
            return "?";
        }
        return method.length() > 8 ? method.substring(0, 8) : method;
    }

    private static String safePath(String path) {
        if (path == null) {
            return "/";
        }
        return path.length() > MAX_PATH_LENGTH ? path.substring(0, MAX_PATH_LENGTH) : path;
    }

    private static String safeUserAgent(String ua) {
        if (ua == null) {
            return null;
        }
        return ua.length() > MAX_USER_AGENT_LENGTH ? ua.substring(0, MAX_USER_AGENT_LENGTH) : ua;
    }

    private static String safeIp(String ip) {
        if (ip == null) {
            return null;
        }
        return ip.length() > MAX_IP_LENGTH ? ip.substring(0, MAX_IP_LENGTH) : ip;
    }

    private static String safeUri(HttpServletRequest request) {
        try {
            return request.getRequestURI();
        } catch (Exception ignored) {
            return "<unknown>";
        }
    }

    /**
     * Honor {@code X-Forwarded-For} (we sit behind the nginx
     * gateway — see {@code /home/unando/.openclaw/nginx/}). XFF can be
     * multi-valued (proxy chain); take the first hop. Fall back to
     * {@link HttpServletRequest#getRemoteAddr()}.
     */
    private static String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        return request.getRemoteAddr();
    }
}
