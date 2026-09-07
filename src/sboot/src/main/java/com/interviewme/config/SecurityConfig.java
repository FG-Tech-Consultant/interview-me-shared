package com.interviewme.config;

import com.interviewme.audit.Oauth2AuditFilter;
import com.interviewme.ratelimit.IpRateLimitFilter;
import com.interviewme.auth.google.GoogleAuthenticationFailureHandler;
import com.interviewme.auth.google.GoogleAuthenticationSuccessHandler;
import com.interviewme.auth.google.GoogleOAuth2UserService;
import com.interviewme.security.JwtAuthenticationFilter;
import com.interviewme.security.OAuth2TenantContextFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final OAuth2TenantContextFilter oauth2TenantContextFilter;
    // Wave 28 (spec 020 Phase 1): observe-only audit on /api/public/v1/*.
    private final Oauth2AuditFilter oauth2AuditFilter;
    // Wave 28 (spec 020 Phase 2 / PM #7 Layer 2): per-IP rate-limit filter
    // on token-burning public chat endpoints + OAuth2 public API.
    private final IpRateLimitFilter ipRateLimitFilter;
    private final UserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    // Wave 26 (spec 018): Google OAuth2 RP/Client beans.
    private final GoogleOAuth2UserService googleOAuth2UserService;
    private final GoogleAuthenticationSuccessHandler googleAuthSuccessHandler;
    private final GoogleAuthenticationFailureHandler googleAuthFailureHandler;

    /**
     * Wave 26 (spec 018-google-oauth-signin) — dedicated chain at Order(0) for
     * the Google OAuth2 RP/Client flow. Matches ONLY the Spring-default OIDC
     * paths so it cannot collide with Wave 21's {@code /oauth2/token} chain.
     *
     * <p>Stateful session policy on this chain only: Spring's OAuth2 Login
     * filter requires server-side session storage between auth-request and
     * callback (state, PKCE verifier). Other chains stay stateless.
     */
    @Bean
    @Order(0)
    public SecurityFilterChain googleLoginChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(
                    "/oauth2/authorization/**",
                    "/login/oauth2/code/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll()
                )
                .oauth2Login(o -> o
                        .userInfoEndpoint(u -> u.oidcUserService(googleOAuth2UserService))
                        .successHandler(googleAuthSuccessHandler)
                        .failureHandler(googleAuthFailureHandler)
                );

        return http.build();
    }

    /**
     * Public API + OAuth2 token chain. Two-chain isolation per ADR-002:
     * the resource server (JWT validator) and the token endpoint live on
     * a separate filter chain so the first-party HMAC JwtAuthenticationFilter
     * never runs against an OAuth2 RSA-signed token (and vice versa).
     *
     * <p>This chain owns the OAuth2 token + revoke endpoints (no first-party
     * auth needed — clients authenticate with Basic / form credentials per
     * RFC 6749 §2.3.1). The /oauth2/authorize + /oauth2/consent/** flow is
     * inherently first-party (uses the user's session-bound JWT) and lives
     * on the Order(2) chain instead.
     *
     * <p>Note (Wave 26): the matcher here is intentionally narrow — it does
     * NOT match {@code /oauth2/authorization/**} (Spring OIDC client init) or
     * {@code /login/oauth2/code/**} (Spring OIDC callback). Those route to
     * the Order(0) chain.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain publicApiSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(
                    "/api/public/v1/**",
                    "/oauth2/token",
                    "/oauth2/revoke",
                    "/.well-known/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/public/v1/companies/*").permitAll()
                        // ADR-007 EP-5 — skill taxonomy is global, no auth needed.
                        .requestMatchers("/api/public/v1/skills/taxonomy").permitAll()
                        .requestMatchers("/oauth2/token", "/oauth2/revoke", "/.well-known/**").permitAll()
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {}))
                .addFilterAfter(oauth2TenantContextFilter, BearerTokenAuthenticationFilter.class)
                // Wave 28 (spec 020 Phase 2 / PM #7 Layer 2) — rate-limit
                // filter sits AFTER the tenant-context filter (so the JWT
                // tenant claim drives per-tenant bucket scoping) and
                // BEFORE the audit filter (so 429s are observed by audit).
                .addFilterAfter(ipRateLimitFilter, OAuth2TenantContextFilter.class)
                // Wave 28 (spec 020 Phase 1) — audit filter sits AFTER the
                // rate-limit filter so it captures the final status code
                // (including 429s emitted by the rate-limit filter). It
                // short-circuits via shouldNotFilter for non-public-API
                // paths in this chain (/oauth2/token, /oauth2/revoke, /.well-known/**).
                .addFilterAfter(oauth2AuditFilter, IpRateLimitFilter.class);

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // API endpoints that require authentication
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/claim", "/api/v1/company/register").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/public/**").permitAll()
                        // Wave 30 — geo autocomplete is open (reference data, no tenant scope)
                        .requestMatchers("/api/v1/locations/**").permitAll()
                        // Wave 30 — sitemap accessible to crawlers
                        .requestMatchers("/sitemap.xml").permitAll()
                        .requestMatchers("/api/internal/test/**").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated()
                        // /oauth2/authorize + /oauth2/consent/** require first-party auth
                        // but return 401 (not 403) when unauthenticated so the SPA can
                        // redirect to /login?return_to=... (Wave 25 spec 017 R-1).
                        .requestMatchers("/oauth2/authorize", "/oauth2/consent/**").permitAll()
                        // Everything else (static resources, SPA routes) is public
                        .anyRequest().permitAll()
                )
                // Send 401 (NOT 403) when an unauthenticated request hits an
                // authenticated endpoint — including the case where an OAuth2
                // RS256 token reaches the first-party HMAC chain and the
                // JwtAuthenticationFilter clears the auth. Without this,
                // Spring Security defaults to AccessDeniedHandler → 403.
                .exceptionHandling(eh -> eh.authenticationEntryPoint(firstPartyAuthEntryPoint()))
                .authenticationProvider(authenticationProvider())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                // Wave 28 (spec 020 Phase 2 / PM #7 Layer 2) — IP rate-limit
                // on the unauthenticated public chat endpoints
                // (/api/public/jobs/**, /api/public/chat/**) which live on
                // this chain (not the bearer-token Order(1) chain). The
                // filter scopes itself by URI prefix in shouldNotFilter, so
                // running it on the broad chain is safe.
                .addFilterBefore(ipRateLimitFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider authProvider = new DaoAuthenticationProvider();
        authProvider.setUserDetailsService(userDetailsService);
        authProvider.setPasswordEncoder(passwordEncoder);
        return authProvider;
    }

    private AuthenticationEntryPoint firstPartyAuthEntryPoint() {
        return (request, response, authException) -> {
            response.setStatus(401);
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write(
                "{\"type\":\"about:blank\","
                    + "\"title\":\"Unauthorized\","
                    + "\"status\":401,"
                    + "\"detail\":\"Authentication is required to access this resource.\"}");
        };
    }
}
