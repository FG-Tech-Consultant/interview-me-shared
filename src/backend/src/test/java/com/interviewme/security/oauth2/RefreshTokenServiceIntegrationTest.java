package com.interviewme.security.oauth2;

import org.junit.jupiter.api.Tag;
import com.interviewme.exception.OAuth2InvalidGrantException;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.OAuth2RefreshToken;
import com.interviewme.repository.OAuth2RefreshTokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies refresh-token rotation + reuse-detection (RFC 6819 §5.2.2.3,
 * OAuth 2.0 BCP §4.13). Spec 017 R-4 / AC-7.
 */
@Tag("docker")
class RefreshTokenServiceIntegrationTest extends AbstractIntegrationTest {

    private static final Long TENANT_ID = 11L;
    private static final Long USER_ID = 42L;
    private static final String CLIENT_ID = "interview-me-mcp-cli-test";

    @Autowired private RefreshTokenService service;
    @Autowired private OAuth2RefreshTokenRepository repository;

    @Test
    void issue_persistsHashedRecord() {
        RefreshTokenService.IssuedRefreshToken issued = service.issue(
            TENANT_ID, USER_ID, CLIENT_ID, "profile:read");

        assertThat(issued.plaintext()).isNotBlank();
        OAuth2RefreshToken row = repository.findByTokenHash(service.hash(issued.plaintext())).orElseThrow();
        assertThat(row.getRevokedAt()).isNull();
        assertThat(row.getFamilyId()).isNotNull();
        assertThat(row.getParentTokenHash()).isNull();
    }

    @Test
    void rotate_revokesPresentedAndIssuesNewInSameFamily() {
        RefreshTokenService.IssuedRefreshToken first = service.issue(
            TENANT_ID, USER_ID, CLIENT_ID, "profile:read");

        RefreshTokenService.IssuedRefreshToken rotated = service.rotate(first.plaintext(), CLIENT_ID);

        OAuth2RefreshToken oldRow = repository.findByTokenHash(service.hash(first.plaintext())).orElseThrow();
        assertThat(oldRow.getRevokedAt()).isNotNull();
        assertThat(oldRow.getRevokedReason()).isEqualTo(OAuth2RefreshToken.REASON_ROTATED);

        OAuth2RefreshToken newRow = repository.findByTokenHash(service.hash(rotated.plaintext())).orElseThrow();
        assertThat(newRow.getFamilyId()).isEqualTo(oldRow.getFamilyId());
        assertThat(newRow.getParentTokenHash()).isEqualTo(oldRow.getTokenHash());
    }

    @Test
    void reusedRefreshToken_killsEntireFamily() {
        RefreshTokenService.IssuedRefreshToken r1 = service.issue(
            TENANT_ID, USER_ID, CLIENT_ID, "profile:read");
        RefreshTokenService.IssuedRefreshToken r2 = service.rotate(r1.plaintext(), CLIENT_ID);

        // Re-presenting r1 (already rotated) must (a) throw and (b) revoke the family.
        assertThatThrownBy(() -> service.rotate(r1.plaintext(), CLIENT_ID))
            .isInstanceOf(OAuth2InvalidGrantException.class);

        // r2 must be killed too — same family.
        OAuth2RefreshToken r2Row = repository.findByTokenHash(service.hash(r2.plaintext())).orElseThrow();
        assertThat(r2Row.getRevokedAt()).isNotNull();
        assertThat(r2Row.getRevokedReason()).isEqualTo(OAuth2RefreshToken.REASON_REUSE_DETECTED);
    }

    @Test
    void rotate_clientMismatch_throws() {
        RefreshTokenService.IssuedRefreshToken first = service.issue(
            TENANT_ID, USER_ID, CLIENT_ID, "profile:read");
        assertThatThrownBy(() -> service.rotate(first.plaintext(), "different-client"))
            .isInstanceOf(OAuth2InvalidGrantException.class);
    }

    @Test
    void revokeByUserAndClient_marksAllActiveTokens() {
        service.issue(TENANT_ID, USER_ID, CLIENT_ID, "profile:read");
        service.issue(TENANT_ID, USER_ID, CLIENT_ID, "profile:write");

        int revoked = service.revokeByUserAndClient(USER_ID, CLIENT_ID);
        assertThat(revoked).isGreaterThanOrEqualTo(2);
    }

    @Test
    void revokeByPlaintext_returnsTrueForKnownToken() {
        RefreshTokenService.IssuedRefreshToken issued = service.issue(
            TENANT_ID, USER_ID, CLIENT_ID, "profile:read");

        boolean found = service.revokeByPlaintext(issued.plaintext());
        assertThat(found).isTrue();

        Optional<OAuth2RefreshToken> rowOpt = repository.findByTokenHash(service.hash(issued.plaintext()));
        assertThat(rowOpt.orElseThrow().getRevokedAt()).isNotNull();
    }
}
