package com.interviewme.controller;

import com.interviewme.security.oauth2.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * RFC 7009 token revocation. Always returns 200 (RFC 7009 §2.2 — never leak
 * token existence to probes). Refresh-token revoke marks the row revoked;
 * access tokens are stateless RS256 so we accept and no-op.
 *
 * <p>Lives on the public API chain alongside /oauth2/token (no first-party
 * auth required — clients may revoke their own tokens; presented token is
 * the credential).
 */
@RestController
@RequiredArgsConstructor
@Slf4j
public class OAuth2RevokeController {

    private final RefreshTokenService refreshTokenService;

    @PostMapping(value = "/oauth2/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> revoke(@RequestParam("token") String token,
                                       @RequestParam(name = "token_type_hint", required = false) String hint) {
        if (token != null && !token.isBlank()) {
            try {
                refreshTokenService.revokeByPlaintext(token);
            } catch (Exception e) {
                // Per RFC 7009 §2.2, return 200 regardless of outcome.
                log.debug("revoke best-effort lookup failed token_type_hint={} : {}", hint, e.getMessage());
            }
        }
        return ResponseEntity.ok().build();
    }
}
