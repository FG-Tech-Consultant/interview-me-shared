package com.interviewme.byok;

import org.junit.jupiter.api.Tag;
import com.interviewme.byok.dto.SaveByokRequest;
import com.interviewme.byok.repository.UserLlmConfigRepository;
import com.interviewme.byok.service.UserLlmConfigService;
import com.interviewme.integration.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cross-tenant defense in depth — once a BYOK config exists for user X
 * in tenant A, neither service-layer reads, decrypts, nor writes from
 * tenant B may succeed against that row. Spec 016 AC-7.
 */
@Tag("docker")
class UserLlmConfigTenantIsolationTest extends AbstractIntegrationTest {

    @Autowired private UserLlmConfigService service;
    @Autowired private UserLlmConfigRepository repository;

    private static final long USER_X = 7001L;
    private static final long TENANT_A = 7100L;
    private static final long TENANT_B = 7200L;

    @BeforeEach
    void cleanRows() {
        repository.deleteAll();
    }

    @Test
    @Transactional
    void readingFromWrongTenant_returnsEmpty() {
        service.saveOrUpdate(USER_X, TENANT_A, new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-xyz"));
        // Tenant B asking for user X's config — service-level filter returns empty
        assertThat(service.getMaskedForUser(USER_X, TENANT_B)).isEmpty();
        assertThat(service.resolveForCall(USER_X, TENANT_B)).isEmpty();
    }

    @Test
    @Transactional
    void writingFromWrongTenant_throwsAccessDenied() {
        service.saveOrUpdate(USER_X, TENANT_A, new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-xyz"));
        // Tenant B trying to overwrite user X's BYOK row → AccessDeniedException
        assertThatThrownBy(() ->
            service.saveOrUpdate(USER_X, TENANT_B, new SaveByokRequest("claude", "claude-3-5-sonnet-20240620", null, "sk-evil")))
            .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @Transactional
    void deletingFromWrongTenant_throwsAccessDenied() {
        service.saveOrUpdate(USER_X, TENANT_A, new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-xyz"));
        assertThatThrownBy(() -> service.delete(USER_X, TENANT_B))
            .isInstanceOf(AccessDeniedException.class);
        // Row preserved
        assertThat(repository.findByUserId(USER_X)).isPresent();
    }
}
