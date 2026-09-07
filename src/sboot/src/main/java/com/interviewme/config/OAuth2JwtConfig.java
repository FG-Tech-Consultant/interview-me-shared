package com.interviewme.config;

import com.interviewme.security.jwk.DatabaseJwkSource;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.ConfigurableJWTProcessor;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Wires the JWT encoder + decoder against {@link DatabaseJwkSource}, the
 * persisted JWK source introduced by Wave 22 (ADR-003).
 *
 * <p>Encoder pulls the ACTIVE key by kid from the JWK source. Decoder
 * iterates over ACTIVE + PREVIOUS so tokens issued before a rotation
 * continue to validate during the 14-day overlap window.
 */
@Configuration
public class OAuth2JwtConfig {

    @Bean
    public JwtEncoder jwtEncoder(DatabaseJwkSource jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    @Bean
    public JwtDecoder jwtDecoder(DatabaseJwkSource jwkSource) {
        ConfigurableJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(
            new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource));
        // Default claims verifier accepts any claims; the resource-server
        // converter applies issuer/audience/expiry checks separately.
        return new NimbusJwtDecoder(processor);
    }
}
