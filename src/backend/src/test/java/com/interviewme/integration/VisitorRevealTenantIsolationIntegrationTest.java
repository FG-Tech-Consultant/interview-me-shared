package com.interviewme.integration;

import com.interviewme.billing.model.RefType;
import com.interviewme.billing.repository.CoinWalletRepository;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.common.util.TenantContext;
import com.interviewme.controller.VisitorController;
import com.interviewme.model.*;
import com.interviewme.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/v1/visitors/{id}/reveal must not let one tenant unmask (or pay for)
 * another tenant's visitor. Drives the real controller + service beans so the
 * HTTP status reflects the actual transaction boundary.
 */
class VisitorRevealTenantIsolationIntegrationTest extends AbstractIntegrationTest {

    private static final long STARTING_BALANCE = 100L;

    @Autowired private VisitorController visitorController;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ProfileRepository profileRepository;
    @Autowired private VisitorRepository visitorRepository;
    @Autowired private ContactRevealRepository contactRevealRepository;
    @Autowired private CoinWalletService coinWalletService;
    @Autowired private CoinWalletRepository coinWalletRepository;

    private MockMvc mockMvc;
    private Long tenantA;
    private Long tenantB;
    private Long visitorOfA;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(visitorController).build();
        tenantA = createTenantWithProfile("reveal-a");
        tenantB = createTenantWithProfile("reveal-b");
        visitorOfA = createVisitor(tenantA);

        coinWalletService.getOrCreateWallet(tenantA);
        coinWalletService.earn(tenantA, (int) STARTING_BALANCE, RefType.ADMIN_GRANT, "grant-a", "test");
        coinWalletService.getOrCreateWallet(tenantB);
        coinWalletService.earn(tenantB, (int) STARTING_BALANCE, RefType.ADMIN_GRANT, "grant-b", "test");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void otherTenantCannotRevealVisitor_noDebitNoRevealRow() throws Exception {
        TenantContext.setTenantId(tenantB);

        mockMvc.perform(post("/api/v1/visitors/{id}/reveal", visitorOfA))
                .andExpect(status().isForbidden());

        TenantContext.clear();
        assertThat(balanceOf(tenantB)).isEqualTo(STARTING_BALANCE);
        assertThat(contactRevealRepository
                .findByTenantIdAndVisitorIdAndExpiresAtAfter(tenantB, visitorOfA, Instant.now()))
                .isEmpty();
    }

    @Test
    void otherTenantWithExistingRevealRowStillForbidden() throws Exception {
        ContactReveal stale = new ContactReveal();
        stale.setTenantId(tenantB);
        stale.setVisitorId(visitorOfA);
        stale.setRevealedAt(Instant.now());
        stale.setExpiresAt(Instant.now().plus(12, ChronoUnit.HOURS));
        contactRevealRepository.save(stale);

        TenantContext.setTenantId(tenantB);

        mockMvc.perform(post("/api/v1/visitors/{id}/reveal", visitorOfA))
                .andExpect(status().isForbidden());

        TenantContext.clear();
        assertThat(balanceOf(tenantB)).isEqualTo(STARTING_BALANCE);
    }

    @Test
    void unknownVisitorIdIsForbidden_noDebit() throws Exception {
        TenantContext.setTenantId(tenantB);

        mockMvc.perform(post("/api/v1/visitors/{id}/reveal", Long.MAX_VALUE))
                .andExpect(status().isForbidden());

        TenantContext.clear();
        assertThat(balanceOf(tenantB)).isEqualTo(STARTING_BALANCE);
    }

    @Test
    void ownerTenantCanRevealOwnVisitor() throws Exception {
        TenantContext.setTenantId(tenantA);

        mockMvc.perform(post("/api/v1/visitors/{id}/reveal", visitorOfA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contactEmail").value("visitor@example.com"));

        TenantContext.clear();
        assertThat(balanceOf(tenantA)).isLessThan(STARTING_BALANCE);
        assertThat(contactRevealRepository
                .findByTenantIdAndVisitorIdAndExpiresAtAfter(tenantA, visitorOfA, Instant.now()))
                .isPresent();
    }

    private long balanceOf(Long tenantId) {
        return coinWalletRepository.findByTenantId(tenantId).orElseThrow().getBalance();
    }

    private Long createTenantWithProfile(String prefix) {
        Tenant tenant = new Tenant();
        tenant.setName(prefix + "-" + System.nanoTime());
        Long tenantId = tenantRepository.save(tenant).getId();

        User user = new User();
        user.setTenantId(tenantId);
        user.setEmail(prefix + "-" + System.nanoTime() + "@test.com");
        user.setPasswordHash("hash");
        user = userRepository.save(user);

        Profile profile = new Profile();
        profile.setTenantId(tenantId);
        profile.setUserId(user.getId());
        profile.setFullName(prefix + " owner");
        profile.setHeadline("Developer");
        profileRepository.save(profile);
        return tenantId;
    }

    private Long createVisitor(Long tenantId) {
        Profile profile = profileRepository.findByTenantId(tenantId).orElseThrow();
        Visitor visitor = new Visitor();
        visitor.setTenantId(tenantId);
        visitor.setProfileId(profile.getId());
        visitor.setName("Visitor A");
        visitor.setCompany("Company A");
        visitor.setJobRole("Recruiter");
        visitor.setContactEmail("visitor@example.com");
        visitor.setContactWhatsapp("+0000000000");
        visitor.setLinkedinUrl("https://linkedin.example/visitor-a");
        visitor.setVisitorToken(UUID.randomUUID().toString());
        return visitorRepository.save(visitor).getId();
    }
}
