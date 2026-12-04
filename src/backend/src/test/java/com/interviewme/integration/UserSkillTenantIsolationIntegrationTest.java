package com.interviewme.integration;

import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.skill.AddUserSkillDto;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.repository.UserSkillRepository;
import com.interviewme.service.UserSkillService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserSkillTenantIsolationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ProfileRepository profileRepository;
    @Autowired private SkillRepository skillRepository;
    @Autowired private UserSkillRepository userSkillRepository;
    @Autowired private UserSkillService userSkillService;

    private Long tenantA;
    private Long tenantB;
    private Long profileA;
    private Long skillId;

    @BeforeEach
    void setUp() {
        tenantA = newTenant("skill-iso-a-");
        tenantB = newTenant("skill-iso-b-");
        profileA = newProfile(tenantA);
        newProfile(tenantB);

        Skill skill = new Skill();
        skill.setName("SkillIso-" + System.nanoTime());
        skill.setCategory("Language");
        skillId = skillRepository.save(skill).getId();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void otherTenantCannotAddSkillToProfile() {
        TenantContext.setTenantId(tenantB);
        AddUserSkillDto dto = new AddUserSkillDto(skillId, 30, 5, null, "HIGH", List.of("planted"), "public");

        assertThatThrownBy(() -> userSkillService.addSkill(profileA, dto))
                .isInstanceOf(AccessDeniedException.class);

        TenantContext.clear();
        assertThat(userSkillRepository.findByProfileIdAndSkillIdAndDeletedAtIsNull(profileA, skillId)).isEmpty();
        assertThat(userSkillRepository.findByProfileIdAndVisibilityAndDeletedAtIsNull(profileA, "public")).isEmpty();
    }

    @Test
    void ownerCanAddSkillToOwnProfile() {
        TenantContext.setTenantId(tenantA);
        AddUserSkillDto dto = new AddUserSkillDto(skillId, 3, 3, null, null, null, "public");

        userSkillService.addSkill(profileA, dto);

        TenantContext.clear();
        assertThat(userSkillRepository.findByProfileIdAndSkillIdAndDeletedAtIsNull(profileA, skillId))
                .hasValueSatisfying(us -> assertThat(us.getTenantId()).isEqualTo(tenantA));
    }

    private Long newTenant(String prefix) {
        Tenant t = new Tenant();
        t.setName(prefix + System.nanoTime());
        return tenantRepository.save(t).getId();
    }

    private Long newProfile(Long tenantId) {
        User u = new User();
        u.setTenantId(tenantId);
        u.setEmail("skill-iso-" + System.nanoTime() + "@test.com");
        u.setPasswordHash("hash");
        u = userRepository.save(u);

        Profile p = new Profile();
        p.setTenantId(tenantId);
        p.setUserId(u.getId());
        p.setFullName("Skill Iso User");
        p.setHeadline("Developer");
        return profileRepository.save(p).getId();
    }
}
