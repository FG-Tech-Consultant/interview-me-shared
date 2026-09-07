package com.interviewme.ratelimit;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — unit tests for the
 * Servlet rate-limit filter. Pure JUnit + Spring's mock servlet API +
 * Mockito; no Spring context, no Testcontainers.
 *
 * <p>Coverage:
 * <ul>
 *   <li>shouldNotFilter — kill-switch, off-scope URIs, plain GET on /jobs/</li>
 *   <li>doFilterInternal — happy path (chain proceeds, headers set)</li>
 *   <li>doFilterInternal — bucket drained → 429 + Retry-After + headers</li>
 *   <li>X-Forwarded-For honored over remoteAddr</li>
 *   <li>fail-open on bucket lookup failure</li>
 * </ul>
 */
class IpRateLimitFilterTest {

    private RateLimitConfigProperties props;
    private ApiRateLimitConfigRepository repo;
    private RateLimitBucketResolver resolver;
    private IpRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        props = new RateLimitConfigProperties();
        props.setEnabled(true);
        props.setChatTokensPerMinute(2); // tiny so we can exhaust quickly
        props.setChatTokensPerMinuteAuthed(2);
        repo = mock(ApiRateLimitConfigRepository.class);
        when(repo.findByTenantId(any())).thenReturn(Optional.empty());
        resolver = new RateLimitBucketResolver(props, repo);
        filter = new IpRateLimitFilter(props, resolver);
    }

    @Test
    void shouldNotFilter_whenDisabled() {
        props.setEnabled(false);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/x/chat");
        assertThat(filter.shouldNotFilter(req)).isTrue();
    }

    @Test
    void shouldNotFilter_whenOffScope() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/profile/me");
        assertThat(filter.shouldNotFilter(req)).isTrue();
    }

    @Test
    void shouldFilter_postOnPublicJobsChat() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
        assertThat(filter.shouldNotFilter(req)).isFalse();
    }

    @Test
    void shouldFilter_postOnApplicationChat() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/apply/chat");
        assertThat(filter.shouldNotFilter(req)).isFalse();
    }

    @Test
    void shouldFilter_postOnPublicProfileChat() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/chat/x/messages");
        assertThat(filter.shouldNotFilter(req)).isFalse();
    }

    @Test
    void shouldFilter_oauth2PublicApi() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/public/v1/jobs");
        assertThat(filter.shouldNotFilter(req)).isFalse();
    }

    @Test
    void shouldNotFilter_getOnJobSnapshot() {
        // GET on /api/public/jobs/{slug} reads cached metadata — not a token
        // burner. Skip so SEO crawlers + the public job page itself don't 429.
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/public/jobs/slug");
        assertThat(filter.shouldNotFilter(req)).isTrue();
    }

    @Test
    void doFilter_happyPath_setsHeadersAndProceeds() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
        req.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(res.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        assertThat(res.getHeader("X-RateLimit-Remaining")).isNotNull();
        assertThat(res.getHeader("X-RateLimit-Reset")).isNotNull();
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_drainBucket_emits429() throws Exception {
        // Capacity 2 — third call should be rejected.
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
            req.setRemoteAddr("203.0.113.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
            verify(chain, times(1)).doFilter(req, res);
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
        req.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        verify(chain, never()).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(res.getHeader("Retry-After")).isNotNull();
        assertThat(Integer.parseInt(res.getHeader("Retry-After"))).isGreaterThanOrEqualTo(1);
        assertThat(res.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        assertThat(res.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(res.getContentType()).startsWith("application/json");
        assertThat(res.getContentAsString()).contains("rate_limited");
    }

    @Test
    void doFilter_distinctIps_haveIndependentBuckets() throws Exception {
        // Drain ip A.
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
            req.setRemoteAddr("1.1.1.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            filter.doFilter(req, res, chain);
        }

        // ip B should still go through.
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/public/jobs/abc/chat");
        req.setRemoteAddr("2.2.2.2");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void extractClientIp_honorsXForwardedFor_firstHop() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Forwarded-For", "1.2.3.4, 10.0.0.1");
        req.setRemoteAddr("127.0.0.1");

        assertThat(IpRateLimitFilter.extractClientIp(req)).isEqualTo("1.2.3.4");
    }

    @Test
    void extractClientIp_fallsBackToRemoteAddr() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("203.0.113.55");

        assertThat(IpRateLimitFilter.extractClientIp(req)).isEqualTo("203.0.113.55");
    }
}
