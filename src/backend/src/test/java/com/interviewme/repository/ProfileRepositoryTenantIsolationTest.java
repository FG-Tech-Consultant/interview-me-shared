package com.interviewme.repository;

import org.junit.jupiter.api.Tag;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.Profile;
import com.interviewme.model.Tenant;
import com.interviewme.security.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
@Tag("docker")
class ProfileRepositoryTenantIsolationTest extends AbstractIntegrationTest {

    @Autowired
    private ProfileRepository profileRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private Long tenant1Id;
    private Long tenant2Id;

    @BeforeEach
    void setUp() {
        Tenant t1 = new Tenant();
        t1.setName("isolation-tenant-1-" + System.nanoTime());
        t1 = tenantRepository.save(t1);
        tenant1Id = t1.getId();

        Tenant t2 = new Tenant();
        t2.setName("isolation-tenant-2-" + System.nanoTime());
        t2 = tenantRepository.save(t2);
        tenant2Id = t2.getId();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void findByIdAndTenantId_OnlyReturnsSameTenantProfile() {
        Profile tenant1Profile = new Profile();
        tenant1Profile.setUserId(System.nanoTime());
        tenant1Profile.setTenantId(tenant1Id);
        tenant1Profile.setFullName("Tenant 1 User");
        tenant1Profile.setHeadline("Developer");
        entityManager.persist(tenant1Profile);

        Profile tenant2Profile = new Profile();
        tenant2Profile.setUserId(System.nanoTime() + 1);
        tenant2Profile.setTenantId(tenant2Id);
        tenant2Profile.setFullName("Tenant 2 User");
        tenant2Profile.setHeadline("Engineer");
        entityManager.persist(tenant2Profile);

        entityManager.flush();
        entityManager.clear();

        Optional<Profile> wrongTenantResult = profileRepository.findByIdAndTenantId(
                tenant2Profile.getId(), tenant1Id
        );

        assertThat(wrongTenantResult).isEmpty();

        Optional<Profile> correctTenantResult = profileRepository.findByIdAndTenantId(
                tenant1Profile.getId(), tenant1Id
        );

        assertThat(correctTenantResult).isPresent();
        assertThat(correctTenantResult.get().getFullName()).isEqualTo("Tenant 1 User");
    }

    @Test
    void existsByUserIdAndDeletedAtIsNull_Works() {
        long userId = System.nanoTime();
        Profile profile = new Profile();
        profile.setUserId(userId);
        profile.setTenantId(tenant1Id);
        profile.setFullName("Test User");
        profile.setHeadline("Tester");
        entityManager.persist(profile);

        entityManager.flush();
        entityManager.clear();

        boolean exists = profileRepository.existsByUserIdAndDeletedAtIsNull(userId);
        assertThat(exists).isTrue();

        boolean notExists = profileRepository.existsByUserIdAndDeletedAtIsNull(userId + 99999L);
        assertThat(notExists).isFalse();
    }

    @Test
    void findByUserIdAndDeletedAtIsNull_Works() {
        long userId = System.nanoTime();
        Profile profile = new Profile();
        profile.setUserId(userId);
        profile.setTenantId(tenant1Id);
        profile.setFullName("Find User");
        profile.setHeadline("Developer");
        entityManager.persist(profile);

        entityManager.flush();
        entityManager.clear();

        Optional<Profile> result = profileRepository.findByUserIdAndDeletedAtIsNull(userId);

        assertThat(result).isPresent();
        assertThat(result.get().getFullName()).isEqualTo("Find User");
    }
}
