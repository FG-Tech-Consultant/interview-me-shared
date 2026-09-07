package com.interviewme.dto.oauth;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * RFC 6749 §5.1 token response. Field names use snake_case per spec —
 * @JsonProperty annotations defend against any global Jackson naming
 * strategy override (e.g. SNAKE_CASE → camelCase migration).
 *
 * <p>refresh_token is only present for user-delegated grants
 * (authorization_code + PKCE, refresh_token). client_credentials still
 * returns null for refresh_token (no public client; clients re-issue with
 * credentials), and JsonInclude.NON_NULL keeps it absent from the wire.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OAuth2TokenResponse(
    @JsonProperty("access_token") String access_token,
    @JsonProperty("token_type") String token_type,
    @JsonProperty("expires_in") long expires_in,
    @JsonProperty("scope") String scope,
    @JsonProperty("refresh_token") String refresh_token
) {
    /** Backwards-compatible 4-arg constructor for client_credentials path. */
    public OAuth2TokenResponse(String accessToken, String tokenType, long expiresIn, String scope) {
        this(accessToken, tokenType, expiresIn, scope, null);
    }
}
