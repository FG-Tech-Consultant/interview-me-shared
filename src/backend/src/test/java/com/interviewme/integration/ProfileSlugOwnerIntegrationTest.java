package com.interviewme.integration;

import com.interviewme.common.util.TenantContext;
import com.interviewme.model.Profile;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 055 Phase 0 — the operator gate resolves the slug owner with a native query, so a
 * logged-in caller of ANOTHER tenant (TenantContext set, Hibernate filter on) still gets the
 * real owner back and is correctly classified as non-operator, instead of "not found".
 */
class ProfileSlugOwnerIntegrationTest extends AbstractIntegrationTest {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ProfileRepository profileRepository;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @Transactional
    void ownerTenantIsResolvedAcrossTheTenantFilter() {
        Tenant owner = new Tenant();
        owner.setName("slug-owner-" + System.nanoTime());
        owner = tenantRepository.save(owner);
        User u = new User();
        u.setTenantId(owner.getId());
        u.setEmail("slug-owner-" + System.nanoTime() + "@test.com");
        u.setPasswordHash("hash");
        u = userRepository.save(u);
        Profile p = new Profile();
        p.setTenantId(owner.getId());
        p.setUserId(u.getId());
        p.setFullName("Slug Owner");
        p.setHeadline("Engineer");
        String slug = "slug-owner-" + (System.nanoTime() % 1_000_000L);
        p.setSlug(slug);
        profileRepository.save(p);

        TenantContext.setTenantId(owner.getId() + 1_000_000L); // a different caller tenant

        assertThat(profileRepository.findBySlugAndDeletedAtIsNull(slug)).isEmpty(); // filtered
        assertThat(profileRepository.findTenantIdBySlugGlobally(slug)).contains(owner.getId());
        assertThat(profileRepository.findTenantIdBySlugGlobally("no-such-slug-055")).isEmpty();
    }
}
