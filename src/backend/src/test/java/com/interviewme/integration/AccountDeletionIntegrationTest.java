package com.interviewme.integration;

import org.junit.jupiter.api.Tag;
import com.interviewme.common.util.TenantContext;
import com.interviewme.model.*;
import com.interviewme.repository.*;
import com.interviewme.service.AccountDeletionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("docker")
class AccountDeletionIntegrationTest extends AbstractIntegrationTest {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ProfileRepository profileRepository;
    @Autowired private JobExperienceRepository jobExperienceRepository;
    @Autowired private EducationRepository educationRepository;
    @Autowired private SkillRepository skillRepository;
    @Autowired private UserSkillRepository userSkillRepository;
    @Autowired private AccountDeletionService accountDeletionService;
    @Autowired private EntityManager entityManager;

    private Long tenantId;
    private Long userId;

    @BeforeEach
    void setUp() {
        Tenant tenant = new Tenant();
        tenant.setName("deletion-tenant-" + System.nanoTime());
        tenant = tenantRepository.save(tenant);
        tenantId = tenant.getId();

        User user = new User();
        user.setTenantId(tenantId);
        user.setEmail("deletion-" + System.nanoTime() + "@test.com");
        user.setPasswordHash("hash");
        user = userRepository.save(user);
        userId = user.getId();

        TenantContext.setTenantId(tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @Transactional
    void deleteAccount_removesAllData() {
        // Create a full account with profile, jobs, education, skills
        Profile profile = new Profile();
        profile.setTenantId(tenantId);
        profile.setUserId(userId);
        profile.setFullName("To Delete");
        profile.setHeadline("Dev");
        profile = profileRepository.save(profile);
        Long profileId = profile.getId();

        JobExperience job = new JobExperience();
        job.setTenantId(tenantId);
        job.setProfileId(profileId);
        job.setCompany("DeleteCo");
        job.setRole("Dev");
        job.setStartDate(LocalDate.of(2020, 1, 1));
        jobExperienceRepository.save(job);

        Education edu = new Education();
        edu.setTenantId(tenantId);
        edu.setProfileId(profileId);
        edu.setDegree("BS CS");
        edu.setInstitution("Test U");
        edu.setEndDate(LocalDate.of(2019, 6, 1));
        educationRepository.save(edu);

        Skill skill = skillRepository.findByNameIgnoreCase("Python").orElseGet(() -> {
            Skill s = new Skill();
            s.setName("Python");
            s.setCategory("Programming");
            return skillRepository.save(s);
        });

        UserSkill us = new UserSkill();
        us.setTenantId(tenantId);
        us.setProfileId(profileId);
        us.setSkillId(skill.getId());
        us.setYearsOfExperience(3);
        us.setProficiencyDepth(7);
        userSkillRepository.save(us);

        // Flush to ensure all data is in the database before native SQL
        entityManager.flush();

        // Verify data exists
        assertThat(profileRepository.findByIdAndTenantId(profileId, tenantId)).isPresent();
        assertThat(jobExperienceRepository.findByProfileIdAndDeletedAtIsNullOrderByStartDateDesc(profileId)).hasSize(1);
        assertThat(educationRepository.findByProfileIdAndDeletedAtIsNullOrderByEndDateDesc(profileId)).hasSize(1);
        assertThat(userSkillRepository.findByProfileIdAndDeletedAtIsNullOrderBySkill_CategoryAscSkill_NameAsc(profileId)).hasSize(1);

        // Delete the entire account
        Map<String, Integer> counts = accountDeletionService.deleteAccount(tenantId, userId);

        // Verify counts
        assertThat(counts.get("profiles")).isEqualTo(1);
        assertThat(counts.get("users")).isEqualTo(1);
        assertThat(counts.get("jobExperiences")).isEqualTo(1);
        assertThat(counts.get("educations")).isEqualTo(1);
        assertThat(counts.get("userSkills")).isEqualTo(1);
        assertThat(counts.get("tenants")).isEqualTo(1);

        // Clear the persistence context so JPA re-reads from DB after native SQL deletes
        entityManager.clear();

        // Verify everything is gone
        assertThat(userRepository.findById(userId)).isEmpty();
        assertThat(tenantRepository.findById(tenantId)).isEmpty();
    }

    /**
     * Regression (DEV, 2026-11-28): DELETE /api/v1/account returned 500 for any account that
     * had made an LLM call — {@code fk_llm_usage_event_user} / {@code fk_llm_usage_event_tenant}
     * are NO ACTION in the Liquibase schema. The integration schema is Hibernate create-drop
     * (no FKs for plain Long columns), so the test re-creates both FKs as in production;
     * Postgres DDL is transactional, so they roll back with the test.
     */
    @Test
    @Transactional
    void deleteAccount_removesLlmUsageEventsThatReferenceUserAndTenant() {
        entityManager.flush();
        entityManager.createNativeQuery("ALTER TABLE llm_usage_event ADD CONSTRAINT fk_llm_usage_event_user_it "
                + "FOREIGN KEY (user_id) REFERENCES users(id)").executeUpdate();
        entityManager.createNativeQuery("ALTER TABLE llm_usage_event ADD CONSTRAINT fk_llm_usage_event_tenant_it "
                + "FOREIGN KEY (tenant_id) REFERENCES tenant(id)").executeUpdate();
        for (int i = 0; i < 2; i++) {
            entityManager.createNativeQuery("INSERT INTO llm_usage_event (tenant_id, user_id, source, provider, model, "
                    + "request_kind, input_tokens, output_tokens, total_tokens, est_input_cost, est_output_cost, "
                    + "est_total_cost, priced, created_at) VALUES (:t, :u, 'PLATFORM', 'openai', 'claude-sonnet-5', "
                    + "'CHAT', 10, 5, 15, 0, 0, 0, false, now())")
                    .setParameter("t", tenantId).setParameter("u", userId).executeUpdate();
        }

        Map<String, Integer> counts = accountDeletionService.deleteAccount(tenantId, userId);

        assertThat(counts.get("llmUsageEvents")).isEqualTo(2);
        assertThat(counts.get("users")).isEqualTo(1);
        assertThat(counts.get("tenants")).isEqualTo(1);
        Number left = (Number) entityManager.createNativeQuery(
                "SELECT count(*) FROM llm_usage_event WHERE tenant_id = :t").setParameter("t", tenantId).getSingleResult();
        assertThat(left.longValue()).isZero();
    }

    @Test
    @Transactional
    void deleteAccount_handlesEmptyAccount() {
        // Flush to ensure data is persisted before native SQL
        entityManager.flush();

        // Account with just user and tenant, no profile or data
        Map<String, Integer> counts = accountDeletionService.deleteAccount(tenantId, userId);

        assertThat(counts.get("users")).isEqualTo(1);
        assertThat(counts.get("tenants")).isEqualTo(1);
        assertThat(counts.get("profiles")).isEqualTo(0);
        assertThat(counts.get("jobExperiences")).isEqualTo(0);
    }
}
