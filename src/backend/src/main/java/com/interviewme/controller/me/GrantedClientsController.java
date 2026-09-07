package com.interviewme.controller.me;

import com.interviewme.model.OAuth2ApiClient;
import com.interviewme.model.OAuth2AuthorizationConsent;
import com.interviewme.model.User;
import com.interviewme.repository.OAuth2ApiClientRepository;
import com.interviewme.repository.OAuth2AuthorizationConsentRepository;
import com.interviewme.security.oauth2.ConsentService;
import com.interviewme.security.oauth2.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

/**
 * "Apps with access" surface. Lists/revokes user-delegated consent grants.
 * Multi-tenant defense in depth: queries scope to the caller's user_id +
 * tenant_id; revoke also wipes refresh tokens for (user_id, client_id) so
 * the integration is dead immediately.
 */
@RestController
@RequestMapping("/api/v1/me/granted-clients")
@RequiredArgsConstructor
@Slf4j
public class GrantedClientsController {

    private final OAuth2AuthorizationConsentRepository consentRepository;
    private final OAuth2ApiClientRepository clientRepository;
    private final ConsentService consentService;
    private final RefreshTokenService refreshTokenService;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<GrantedClientDto>> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        List<OAuth2AuthorizationConsent> consents = consentRepository.findActiveForUser(
            user.getId(), user.getTenantId(), OffsetDateTime.now());

        List<GrantedClientDto> rows = consents.stream()
            .map(c -> {
                OAuth2ApiClient client = clientRepository.findByClientId(c.getClientId()).orElse(null);
                String name = client != null ? client.getClientName() : c.getClientId();
                return new GrantedClientDto(
                    c.getClientId(),
                    name,
                    Arrays.asList(c.getScopes().trim().split("\\s+")),
                    c.getGrantedAt() != null ? c.getGrantedAt() : c.getCreatedAt(),
                    c.getExpiresAt());
            })
            .toList();
        return ResponseEntity.ok(rows);
    }

    @DeleteMapping("/{clientId}")
    @Transactional
    public ResponseEntity<Void> revoke(@PathVariable("clientId") String clientId,
                                        Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        consentService.revoke(user.getId(), clientId);
        int revoked = refreshTokenService.revokeByUserAndClient(user.getId(), clientId);
        log.info("User {} revoked client {} — {} refresh tokens invalidated",
            user.getId(), clientId, revoked);
        return ResponseEntity.noContent().build();
    }

    public record GrantedClientDto(
        String clientId,
        String clientName,
        List<String> scopes,
        OffsetDateTime grantedAt,
        OffsetDateTime expiresAt
    ) {}
}
