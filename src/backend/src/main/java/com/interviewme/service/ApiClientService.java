package com.interviewme.service;

import com.interviewme.dto.oauth.ApiClientCreateRequest;
import com.interviewme.dto.oauth.ApiClientCreatedResponse;
import com.interviewme.dto.oauth.ApiClientResponse;
import com.interviewme.model.OAuth2ApiClient;
import com.interviewme.model.User;
import com.interviewme.repository.OAuth2ApiClientRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ApiClientService {

    private static final Set<String> COMPANY_ADMIN_SCOPES = Set.of(
        "profile:read",
        "profile:write",
        "jobs:read",
        "jobs:write",
        "applications:read",
        "applications:write",
        "candidates:search",
        "candidates:read",
        "audit:read"
    );

    private static final Set<String> USER_SCOPES = Set.of(
        "profile:read",
        "profile:write"
    );

    // Spec 041 — partner integration clients (create/populate professional
    // accounts) are powerful, so the provisioning scope is grantable only when
    // an ADMIN mints the client.
    private static final Set<String> ADMIN_SCOPES = Set.of(
        "professionals:provision",
        "profile:read",
        "profile:write"
    );

    private final OAuth2ApiClientRepository clientRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom secureRandom = new SecureRandom();

    @Transactional(readOnly = true)
    public List<ApiClientResponse> list(User user) {
        return clientRepository.findByTenantIdOrderByCreatedAtDesc(user.getTenantId())
            .stream()
            .map(ApiClientService::toResponse)
            .toList();
    }

    @Transactional
    public ApiClientCreatedResponse create(User user, ApiClientCreateRequest request) {
        Set<String> scopes = new TreeSet<>(request.scopes());
        if (!allowedScopes(user).containsAll(scopes)) {
            throw new AccessDeniedException("One or more scopes cannot be granted by this user");
        }

        String clientId = "im_" + UUID.randomUUID().toString().replace("-", "");
        String clientSecret = generateSecret();

        OAuth2ApiClient client = new OAuth2ApiClient();
        client.setTenantId(user.getTenantId());
        client.setCreatedByUserId(user.getId());
        client.setClientId(clientId);
        client.setClientSecretHash(passwordEncoder.encode(clientSecret));
        client.setClientName(request.name().trim());
        client.setScopes(String.join(" ", scopes));
        client.setGrantTypes("client_credentials");

        OAuth2ApiClient saved = clientRepository.save(client);
        return new ApiClientCreatedResponse(
            saved.getId(),
            saved.getClientId(),
            clientSecret,
            saved.getClientName(),
            scopes,
            saved.getCreatedAt()
        );
    }

    @Transactional
    public void revoke(User user, Long id) {
        OAuth2ApiClient client = clientRepository.findByIdAndTenantId(id, user.getTenantId())
            .orElseThrow(() -> new EntityNotFoundException("API client not found: " + id));
        client.setRevokedAt(OffsetDateTime.now());
        clientRepository.save(client);
    }

    private String generateSecret() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return "im_secret_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Set<String> allowedScopes(User user) {
        if ("ADMIN".equals(user.getRole())) {
            return ADMIN_SCOPES;
        }
        if ("COMPANY_ADMIN".equals(user.getRole())) {
            return COMPANY_ADMIN_SCOPES;
        }
        if ("USER".equals(user.getRole())) {
            return USER_SCOPES;
        }
        return Set.of();
    }

    private static ApiClientResponse toResponse(OAuth2ApiClient client) {
        return new ApiClientResponse(
            client.getId(),
            client.getClientId(),
            client.getClientName(),
            Set.of(client.getScopes().split(" ")),
            client.getCreatedAt(),
            client.getLastUsedAt(),
            client.getRevokedAt()
        );
    }
}
