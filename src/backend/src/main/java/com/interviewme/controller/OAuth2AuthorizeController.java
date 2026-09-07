package com.interviewme.controller;

import com.interviewme.exception.OAuth2InvalidRequestException;
import com.interviewme.model.OAuth2ApiClient;
import com.interviewme.model.User;
import com.interviewme.repository.OAuth2ApiClientRepository;
import com.interviewme.security.oauth2.AuthorizationCodeService;
import com.interviewme.security.oauth2.AuthorizeRequestStore;
import com.interviewme.security.oauth2.ConsentService;
import com.interviewme.security.oauth2.PkceService;
import com.interviewme.security.oauth2.RedirectUriValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * /oauth2/authorize, /oauth2/consent/*, /oauth2/revoke entry points.
 *
 * <p>Wave 25 (spec 017). Lives on the first-party chain (Order=2) because
 * these endpoints require the existing email+password JWT login — putting
 * them on the public chain (which only knows OAuth2 RS256) would prevent
 * authentication. /oauth2/token and /oauth2/revoke remain on the public
 * chain (per spec Surface Area table).
 */
@RestController
@RequestMapping("/oauth2")
@RequiredArgsConstructor
@Slf4j
public class OAuth2AuthorizeController {

    private final OAuth2ApiClientRepository clientRepository;
    private final AuthorizeRequestStore requestStore;
    private final RedirectUriValidator redirectUriValidator;
    private final ConsentService consentService;
    private final AuthorizationCodeService authorizationCodeService;

    /**
     * Entry point for the PKCE flow. If the user is not authenticated, returns
     * 401 with a JSON body containing the login URL the SPA should redirect
     * to. The SPA hydrates `?return_to=` with the original authorize URL so
     * the user lands back here after login.
     *
     * <p>If authenticated and consent already covers the requested scopes,
     * issues an authorization code and returns 200 with the redirect URL the
     * SPA should send the browser to. Otherwise stashes the request and
     * returns the consent URL to navigate to.
     */
    @GetMapping("/authorize")
    @Transactional
    public ResponseEntity<Map<String, Object>> authorize(
            @RequestParam(name = "response_type") String responseType,
            @RequestParam(name = "client_id") String clientId,
            @RequestParam(name = "redirect_uri") String redirectUri,
            @RequestParam(name = "code_challenge") String codeChallenge,
            @RequestParam(name = "code_challenge_method") String codeChallengeMethod,
            @RequestParam(name = "scope") String scope,
            @RequestParam(name = "state", required = false) String state,
            Authentication authentication) {

        if (!"code".equals(responseType)) {
            throw new OAuth2InvalidRequestException("response_type must be 'code'");
        }
        if (!PkceService.METHOD_S256.equals(codeChallengeMethod)) {
            // OAuth 2.0 Security BCP §2.1.1.
            throw new OAuth2InvalidRequestException(
                "code_challenge_method must be S256 (plain is not supported)");
        }
        if (codeChallenge == null || codeChallenge.isBlank()) {
            throw new OAuth2InvalidRequestException("code_challenge is required");
        }

        OAuth2ApiClient client = clientRepository.findByClientId(clientId)
            .filter(c -> c.getRevokedAt() == null)
            .orElseThrow(() -> new OAuth2InvalidRequestException("Unknown client_id"));
        if (!client.isPublicClient()) {
            // Spec 017 R-2: PKCE is required for public clients; the authorize
            // endpoint is for public clients only. Confidential clients keep
            // using client_credentials.
            throw new OAuth2InvalidRequestException(
                "client_id is not registered as public — use client_credentials");
        }
        redirectUriValidator.validate(redirectUri, client.getRedirectUris());

        Set<String> requestedScopes = new TreeSet<>(Arrays.asList(scope.trim().split("\\s+")));
        Set<String> registeredScopes = new TreeSet<>(Arrays.asList(client.getScopes().trim().split("\\s+")));
        if (!registeredScopes.containsAll(requestedScopes)) {
            throw new OAuth2InvalidRequestException("Requested scope exceeds registered scopes");
        }

        if (authentication == null || !(authentication.getPrincipal() instanceof User)) {
            // 401 + structured payload telling the SPA where to redirect.
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("authenticated", false);
            body.put("login_url", "/login?return_to="
                + URLEncoder.encode(buildAuthorizeUrl(responseType, clientId, redirectUri,
                    codeChallenge, codeChallengeMethod, scope, state), StandardCharsets.UTF_8));
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
        }
        User user = (User) authentication.getPrincipal();

        // Auto-grant fast path: existing consent covers the requested scopes
        // AND the registered client allows auto-grant. If either fails, we
        // route to the consent UI so the user can decide explicitly.
        boolean canAutoGrant = client.isAutoGrantConsent()
            && consentService.hasSufficientConsent(user.getId(), clientId, scope);

        if (canAutoGrant) {
            String code = authorizationCodeService.issue(
                user.getTenantId(), user.getId(), clientId, scope,
                redirectUri, codeChallenge, codeChallengeMethod, state);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("authenticated", true);
            body.put("redirect", buildCodeRedirect(redirectUri, code, state));
            return ResponseEntity.ok(body);
        }

        AuthorizeRequestStore.Pending pending = AuthorizeRequestStore.Pending.of(
            clientId, redirectUri, scope, state, codeChallenge, codeChallengeMethod);
        String authorizeId = requestStore.save(pending);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", true);
        body.put("consent_url", "/oauth2/consent?authorize_id=" + authorizeId);
        return ResponseEntity.ok(body);
    }

    /**
     * Returns the consent context (client name, requested scopes) for a
     * pending authorize request. The React consent page renders this.
     */
    @GetMapping("/consent")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> consentContext(
            @RequestParam("authorize_id") String authorizeId,
            Authentication authentication) {
        requireUser(authentication);
        AuthorizeRequestStore.Pending pending = requestStore.peek(authorizeId);
        if (pending == null) {
            throw new OAuth2InvalidRequestException("authorize_id is unknown or expired");
        }
        OAuth2ApiClient client = clientRepository.findByClientId(pending.clientId())
            .orElseThrow(() -> new OAuth2InvalidRequestException("Unknown client_id"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorize_id", authorizeId);
        body.put("client_id", client.getClientId());
        body.put("client_name", client.getClientName());
        body.put("scopes", Arrays.asList(pending.scope().trim().split("\\s+")));
        return ResponseEntity.ok(body);
    }

    @PostMapping("/consent/approve")
    @Transactional
    public ResponseEntity<Map<String, Object>> approve(
            @RequestBody ConsentDecisionRequest req,
            Authentication authentication) {
        User user = requireUser(authentication);
        AuthorizeRequestStore.Pending pending = requestStore.pop(req.authorize_id());
        if (pending == null) {
            throw new OAuth2InvalidRequestException("authorize_id is unknown or expired");
        }
        consentService.record(
            user.getId(), user.getTenantId(), pending.clientId(),
            pending.scope(), Boolean.TRUE.equals(req.remember_30d()));
        String code = authorizationCodeService.issue(
            user.getTenantId(), user.getId(), pending.clientId(), pending.scope(),
            pending.redirectUri(), pending.codeChallenge(), pending.codeChallengeMethod(),
            pending.state());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("redirect", buildCodeRedirect(pending.redirectUri(), code, pending.state()));
        return ResponseEntity.ok(body);
    }

    @PostMapping("/consent/deny")
    @Transactional
    public ResponseEntity<Map<String, Object>> deny(
            @RequestBody ConsentDecisionRequest req,
            Authentication authentication) {
        requireUser(authentication);
        AuthorizeRequestStore.Pending pending = requestStore.pop(req.authorize_id());
        if (pending == null) {
            throw new OAuth2InvalidRequestException("authorize_id is unknown or expired");
        }
        StringBuilder sb = new StringBuilder(pending.redirectUri());
        sb.append(pending.redirectUri().contains("?") ? "&" : "?");
        sb.append("error=access_denied");
        if (pending.state() != null && !pending.state().isBlank()) {
            sb.append("&state=").append(URLEncoder.encode(pending.state(), StandardCharsets.UTF_8));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("redirect", sb.toString());
        return ResponseEntity.ok(body);
    }

    private User requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User)) {
            throw new org.springframework.security.access.AccessDeniedException(
                "Authentication required");
        }
        return (User) authentication.getPrincipal();
    }

    private String buildAuthorizeUrl(String responseType, String clientId, String redirectUri,
                                     String codeChallenge, String codeChallengeMethod,
                                     String scope, String state) {
        StringBuilder sb = new StringBuilder("/oauth2/authorize?response_type=")
            .append(URLEncoder.encode(responseType, StandardCharsets.UTF_8))
            .append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8))
            .append("&redirect_uri=").append(URLEncoder.encode(redirectUri, StandardCharsets.UTF_8))
            .append("&code_challenge=").append(URLEncoder.encode(codeChallenge, StandardCharsets.UTF_8))
            .append("&code_challenge_method=").append(URLEncoder.encode(codeChallengeMethod, StandardCharsets.UTF_8))
            .append("&scope=").append(URLEncoder.encode(scope, StandardCharsets.UTF_8));
        if (state != null && !state.isBlank()) {
            sb.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private String buildCodeRedirect(String redirectUri, String code, String state) {
        StringBuilder sb = new StringBuilder(redirectUri);
        sb.append(redirectUri.contains("?") ? "&" : "?");
        sb.append("code=").append(URLEncoder.encode(code, StandardCharsets.UTF_8));
        if (state != null && !state.isBlank()) {
            sb.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    public record ConsentDecisionRequest(String authorize_id, Boolean remember_30d) {}
}
