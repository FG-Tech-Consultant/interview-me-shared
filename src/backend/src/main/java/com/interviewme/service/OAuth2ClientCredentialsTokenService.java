package com.interviewme.service;

import com.interviewme.dto.oauth.OAuth2TokenResponse;
import com.interviewme.exception.OAuth2InvalidScopeException;
import com.interviewme.model.OAuth2ApiClient;
import com.interviewme.repository.OAuth2ApiClientRepository;
import com.interviewme.security.jwk.DatabaseJwkSource;
import com.nimbusds.jose.jwk.RSAKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class OAuth2ClientCredentialsTokenService {

    private static final long ACCESS_TOKEN_TTL_SECONDS = 3600;

    private final OAuth2ApiClientRepository clientRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final DatabaseJwkSource jwkSource;

    @Value("${interviewme.oauth2.issuer:https://dev-apps.fhgomes.com/interviewme-app}")
    private String issuer;

    @Transactional
    public OAuth2TokenResponse issueClientCredentialsToken(String clientId, String clientSecret, String requestedScope) {
        OAuth2ApiClient client = clientRepository.findByClientId(clientId)
            .filter(c -> c.getRevokedAt() == null)
            .filter(c -> c.getGrantTypes().contains("client_credentials"))
            .orElseThrow(() -> new BadCredentialsException("Invalid client credentials"));

        if (!passwordEncoder.matches(clientSecret, client.getClientSecretHash())) {
            throw new BadCredentialsException("Invalid client credentials");
        }

        Set<String> grantedScopes = resolveScopes(client.getScopes(), requestedScope);
        Instant now = Instant.now();
        // No `user_id` claim for client_credentials — the grant cannot
        // impersonate a user. Per spec line 193: sub = "client:<client_id>",
        // user_id absent. user-delegated grants (authorization_code+PKCE)
        // ship in Wave 22 and will populate user_id.
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer(issuer)
            .subject("client:" + client.getClientId())
            .audience(List.of("api"))
            .issuedAt(now)
            .expiresAt(now.plusSeconds(ACCESS_TOKEN_TTL_SECONDS))
            .id(UUID.randomUUID().toString())
            .claim("client_id", client.getClientId())
            .claim("tenant_id", client.getTenantId())
            .claim("scope", String.join(" ", grantedScopes))
            .build();

        client.setLastUsedAt(OffsetDateTime.now());
        clientRepository.save(client);

        // Bind the token to the current ACTIVE kid so verifiers can fetch
        // the matching JWK from /.well-known/jwks.json after rotation.
        RSAKey active = jwkSource.activeSigningKey();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
            .keyId(active.getKeyID())
            .build();

        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new OAuth2TokenResponse(token, "Bearer", ACCESS_TOKEN_TTL_SECONDS, String.join(" ", grantedScopes));
    }

    private Set<String> resolveScopes(String allowedScopeString, String requestedScopeString) {
        Set<String> allowed = new TreeSet<>(Arrays.asList(allowedScopeString.split(" ")));
        if (requestedScopeString == null || requestedScopeString.isBlank()) {
            return allowed;
        }

        Set<String> requested = new TreeSet<>(Arrays.asList(requestedScopeString.trim().split("\\s+")));
        if (!allowed.containsAll(requested)) {
            // RFC 6749 §5.2 invalid_scope -> 400, NOT 401. BadCredentialsException
            // would surface as 401, breaking spec-compliant clients.
            throw new OAuth2InvalidScopeException(
                "Requested scope cannot exceed registered scopes.");
        }
        return requested;
    }
}
