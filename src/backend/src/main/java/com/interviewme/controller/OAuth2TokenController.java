package com.interviewme.controller;

import com.interviewme.dto.oauth.OAuth2TokenResponse;
import com.interviewme.exception.OAuth2InvalidRequestException;
import com.interviewme.exception.OAuth2UnsupportedGrantTypeException;
import com.interviewme.model.OAuth2Authorization;
import com.interviewme.security.oauth2.AuthorizationCodeService;
import com.interviewme.security.oauth2.UserDelegatedTokenService;
import com.interviewme.service.OAuth2ClientCredentialsTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class OAuth2TokenController {

    private final OAuth2ClientCredentialsTokenService tokenService;
    private final AuthorizationCodeService authorizationCodeService;
    private final UserDelegatedTokenService userDelegatedTokenService;

    @PostMapping(value = "/oauth2/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<OAuth2TokenResponse> token(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam Map<String, String> form) {
        String grantType = form.get("grant_type");
        if (grantType == null || grantType.isBlank()) {
            throw new OAuth2InvalidRequestException("grant_type is required");
        }
        return switch (grantType) {
            case "client_credentials" -> handleClientCredentials(authorization, form);
            case "authorization_code" -> handleAuthorizationCode(form);
            case "refresh_token" -> handleRefreshToken(form);
            default -> throw new OAuth2UnsupportedGrantTypeException(
                "Unsupported grant_type: " + grantType);
        };
    }

    private ResponseEntity<OAuth2TokenResponse> handleClientCredentials(String authorization,
                                                                        Map<String, String> form) {
        ClientCredentials credentials = resolveCredentials(authorization, form);
        OAuth2TokenResponse response = tokenService.issueClientCredentialsToken(
            credentials.clientId(),
            credentials.clientSecret(),
            form.get("scope")
        );
        return ResponseEntity.ok(response);
    }

    private ResponseEntity<OAuth2TokenResponse> handleAuthorizationCode(Map<String, String> form) {
        String code = require(form, "code");
        String codeVerifier = require(form, "code_verifier");
        String redirectUri = require(form, "redirect_uri");
        String clientId = require(form, "client_id");
        OAuth2Authorization auth = authorizationCodeService.exchange(code, codeVerifier, redirectUri, clientId);
        UserDelegatedTokenService.Issued issued = userDelegatedTokenService.issueForAuthorizationCode(
            auth.getTenantId(), auth.getUserId(), auth.getClientId(), auth.getScopes());
        return ResponseEntity.ok(userDelegatedTokenService.toResponse(issued));
    }

    private ResponseEntity<OAuth2TokenResponse> handleRefreshToken(Map<String, String> form) {
        String refreshToken = require(form, "refresh_token");
        String clientId = require(form, "client_id");
        UserDelegatedTokenService.Issued issued = userDelegatedTokenService.rotateRefresh(refreshToken, clientId);
        return ResponseEntity.ok(userDelegatedTokenService.toResponse(issued));
    }

    private String require(Map<String, String> form, String key) {
        String value = form.get(key);
        if (value == null || value.isBlank()) {
            throw new OAuth2InvalidRequestException(key + " is required");
        }
        return value;
    }

    private ClientCredentials resolveCredentials(String authorization, Map<String, String> form) {
        if (StringUtils.hasText(authorization) && authorization.startsWith("Basic ")) {
            String decoded = new String(Base64.getDecoder().decode(authorization.substring(6)), StandardCharsets.UTF_8);
            int separator = decoded.indexOf(':');
            if (separator > 0) {
                return new ClientCredentials(decoded.substring(0, separator), decoded.substring(separator + 1));
            }
        }
        return new ClientCredentials(form.get("client_id"), form.get("client_secret"));
    }

    private record ClientCredentials(String clientId, String clientSecret) {}
}
