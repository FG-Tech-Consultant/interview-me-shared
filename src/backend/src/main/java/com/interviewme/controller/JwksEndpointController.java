package com.interviewme.controller;

import com.interviewme.security.jwk.DatabaseJwkSource;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Publishes the OAuth2 signing keys as a JWKS document per RFC 7517.
 *
 * <p>The endpoint is on the public security chain (Order(1) in
 * {@code SecurityConfig}) which already permits
 * {@code /.well-known/**}. No tenant scoping — JWK metadata is
 * issuer-wide by design.
 *
 * <p>{@code Cache-Control: public, max-age=300} matches the in-process
 * 5-minute cache TTL of {@link DatabaseJwkSource} so external verifiers
 * never poll faster than we can serve fresh data.
 */
@RestController
@RequestMapping("/.well-known")
@RequiredArgsConstructor
public class JwksEndpointController {

    private final DatabaseJwkSource jwkSource;

    @GetMapping(value = "/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> jwks() {
        Map<String, Object> body = jwkSource.currentSet().toPublicJWKSet().toJSONObject();
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(300, TimeUnit.SECONDS).cachePublic())
            .body(body);
    }
}
