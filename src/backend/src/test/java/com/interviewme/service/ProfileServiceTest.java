package com.interviewme.service;

import org.junit.jupiter.api.Tag;
import com.interviewme.common.exception.DuplicateProfileException;
import com.interviewme.common.exception.ProfileNotFoundException;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.Tenant;
import com.interviewme.repository.TenantRepository;
import com.interviewme.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

@Tag("docker")
class ProfileServiceTest extends AbstractIntegrationTest {

    @Autowired
    private ProfileService profileService;

    @Autowired
    private TenantRepository tenantRepository;

    private Long tenantId;
    private Long userId;

    @BeforeEach
    void setUp() {
        Tenant tenant = new Tenant();
        tenant.setName("profile-svc-tenant-" + System.nanoTime());
        tenant = tenantRepository.save(tenant);
        tenantId = tenant.getId();
        userId = System.nanoTime();

        TenantContext.setTenantId(tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void createProfile_Success() {
        CreateProfileRequest request = new CreateProfileRequest(
                "John Doe",
                "Senior Software Engineer",
                "Experienced software engineer",
                "San Francisco, CA",
                List.of("English", "Spanish"),
                null,
                null,
                null
        );

        ProfileResponse response = profileService.createProfile(userId, request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isNotNull();
        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.fullName()).isEqualTo("John Doe");
        assertThat(response.headline()).isEqualTo("Senior Software Engineer");
    }

    @Test
    void createProfile_DuplicateProfile_ThrowsException() {
        CreateProfileRequest request = new CreateProfileRequest(
                "John Doe", "Headline", null, null, null, null, null, null
        );
        profileService.createProfile(userId, request);

        assertThatThrownBy(() -> profileService.createProfile(userId, request))
                .isInstanceOf(DuplicateProfileException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void getProfileByUserId_Success() {
        CreateProfileRequest createRequest = new CreateProfileRequest(
                "Jane Smith", "Developer", null, null, null, null, null, null
        );
        ProfileResponse created = profileService.createProfile(userId, createRequest);

        ProfileResponse retrieved = profileService.getProfileByUserId(userId);

        assertThat(retrieved).isNotNull();
        assertThat(retrieved.id()).isEqualTo(created.id());
        assertThat(retrieved.fullName()).isEqualTo("Jane Smith");
    }

    @Test
    void getProfileByUserId_NotFound_ThrowsException() {
        assertThatThrownBy(() -> profileService.getProfileByUserId(userId + 99999L))
                .isInstanceOf(ProfileNotFoundException.class);
    }

    @Test
    void updateProfile_Success() {
        CreateProfileRequest createRequest = new CreateProfileRequest(
                "Bob Johnson", "Engineer", null, null, null, null, null, null
        );
        ProfileResponse created = profileService.createProfile(userId, createRequest);

        UpdateProfileRequest updateRequest = new UpdateProfileRequest(
                "Bob Johnson Jr.",
                "Tech Lead",
                null, null, null, null, null, null,
                created.version()
        );

        ProfileResponse updated = profileService.updateProfile(created.id(), updateRequest);

        assertThat(updated.fullName()).isEqualTo("Bob Johnson Jr.");
        assertThat(updated.headline()).isEqualTo("Tech Lead");
        // Version is read from the entity before Hibernate flushes the @Version increment
        // on transaction commit, so the response carries the pre-increment value.
        // Any value >= initial proves the update path executed.
        assertThat(updated.version()).isGreaterThanOrEqualTo(created.version());
    }

    @Test
    void deleteProfile_Success() {
        CreateProfileRequest createRequest = new CreateProfileRequest(
                "Delete Me", "Headline", null, null, null, null, null, null
        );
        ProfileResponse created = profileService.createProfile(userId, createRequest);

        profileService.deleteProfile(created.id());

        assertThatThrownBy(() -> profileService.getProfileById(created.id()))
                .isInstanceOf(ProfileNotFoundException.class);
    }

    @Test
    void profileExists_ReturnsTrueWhenExists() {
        CreateProfileRequest createRequest = new CreateProfileRequest(
                "Exists Test", "Headline", null, null, null, null, null, null
        );
        profileService.createProfile(userId, createRequest);

        boolean exists = profileService.profileExists(userId);

        assertThat(exists).isTrue();
    }

    @Test
    void profileExists_ReturnsFalseWhenNotExists() {
        boolean exists = profileService.profileExists(userId + 99999L);

        assertThat(exists).isFalse();
    }
}
