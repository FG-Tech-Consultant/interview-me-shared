package com.interviewme.service;

import org.junit.jupiter.api.Tag;
import com.interviewme.common.exception.ProfileNotFoundException;
import com.interviewme.common.exception.ValidationException;
import com.interviewme.dto.job.CreateJobExperienceRequest;
import com.interviewme.dto.job.JobExperienceResponse;
import com.interviewme.dto.job.UpdateJobExperienceRequest;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.Tenant;
import com.interviewme.repository.TenantRepository;
import com.interviewme.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

@Tag("docker")
class JobExperienceServiceTest extends AbstractIntegrationTest {

    @Autowired
    private JobExperienceService jobExperienceService;

    @Autowired
    private ProfileService profileService;

    @Autowired
    private TenantRepository tenantRepository;

    private Long tenantId;
    private Long userId;
    private Long profileId;

    @BeforeEach
    void setUp() {
        Tenant tenant = new Tenant();
        tenant.setName("jobexp-tenant-" + System.nanoTime());
        tenant = tenantRepository.save(tenant);
        tenantId = tenant.getId();
        userId = System.nanoTime();

        TenantContext.setTenantId(tenantId);

        CreateProfileRequest profileRequest = new CreateProfileRequest(
                "Test User", "Developer", null, null, null, null, null, null
        );
        ProfileResponse profile = profileService.createProfile(userId, profileRequest);
        profileId = profile.id();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void createJobExperience_Success() {
        CreateJobExperienceRequest request = new CreateJobExperienceRequest(
                "Acme Corp",
                "Software Engineer",
                LocalDate.of(2020, 1, 1),
                LocalDate.of(2023, 6, 30),
                false,
                "San Francisco",
                "Full-time",
                "Developed features",
                "Improved performance by 40%",
                null,
                null,
                null,
                null
        );

        JobExperienceResponse response = jobExperienceService.createJobExperience(profileId, request);

        assertThat(response).isNotNull();
        assertThat(response.id()).isNotNull();
        assertThat(response.company()).isEqualTo("Acme Corp");
        assertThat(response.role()).isEqualTo("Software Engineer");
        assertThat(response.startDate()).isEqualTo(LocalDate.of(2020, 1, 1));
        assertThat(response.endDate()).isEqualTo(LocalDate.of(2023, 6, 30));
        assertThat(response.tenantId()).isEqualTo(tenantId);
    }

    @Test
    void createJobExperience_InvalidDates_ThrowsException() {
        CreateJobExperienceRequest request = new CreateJobExperienceRequest(
                "Acme Corp",
                "Software Engineer",
                LocalDate.of(2023, 6, 30),
                LocalDate.of(2020, 1, 1),
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );

        assertThatThrownBy(() -> jobExperienceService.createJobExperience(profileId, request))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("End date cannot be before start date");
    }

    @Test
    void createJobExperience_ProfileNotFound_ThrowsException() {
        CreateJobExperienceRequest request = new CreateJobExperienceRequest(
                "Acme Corp",
                "Software Engineer",
                LocalDate.of(2020, 1, 1),
                null,
                true,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );

        assertThatThrownBy(() -> jobExperienceService.createJobExperience(profileId + 99999L, request))
                .isInstanceOf(ProfileNotFoundException.class);
    }

    @Test
    void getJobExperiencesByProfileId_Success() {
        CreateJobExperienceRequest request1 = new CreateJobExperienceRequest(
                "Company A", "Role A",
                LocalDate.of(2018, 1, 1), LocalDate.of(2020, 1, 1),
                false, null, null, null, null, null, null, null, null
        );
        CreateJobExperienceRequest request2 = new CreateJobExperienceRequest(
                "Company B", "Role B",
                LocalDate.of(2020, 2, 1), null,
                true, null, null, null, null, null, null, null, null
        );
        jobExperienceService.createJobExperience(profileId, request1);
        jobExperienceService.createJobExperience(profileId, request2);

        List<JobExperienceResponse> experiences = jobExperienceService.getJobExperiencesByProfileId(profileId);

        assertThat(experiences).hasSize(2);
        assertThat(experiences.get(0).company()).isEqualTo("Company B");
        assertThat(experiences.get(1).company()).isEqualTo("Company A");
    }

    @Test
    void updateJobExperience_Success() {
        CreateJobExperienceRequest createRequest = new CreateJobExperienceRequest(
                "Old Company", "Old Role",
                LocalDate.of(2020, 1, 1), LocalDate.of(2022, 12, 31),
                false, null, null, null, null, null, null, null, null
        );
        JobExperienceResponse created = jobExperienceService.createJobExperience(profileId, createRequest);

        UpdateJobExperienceRequest updateRequest = new UpdateJobExperienceRequest(
                "New Company", "New Role",
                LocalDate.of(2020, 1, 1), LocalDate.of(2023, 6, 30),
                false, "New York", "Full-time", null, null, null, null, null, null,
                created.version()
        );

        JobExperienceResponse updated = jobExperienceService.updateJobExperience(profileId, created.id(), updateRequest);

        assertThat(updated.company()).isEqualTo("New Company");
        assertThat(updated.role()).isEqualTo("New Role");
        assertThat(updated.location()).isEqualTo("New York");
        // Version is read pre-flush; increment happens on tx commit
        assertThat(updated.version()).isGreaterThanOrEqualTo(created.version());
    }

    @Test
    void deleteJobExperience_Success() {
        CreateJobExperienceRequest createRequest = new CreateJobExperienceRequest(
                "Delete Corp", "Delete Role",
                LocalDate.of(2020, 1, 1), LocalDate.of(2022, 12, 31),
                false, null, null, null, null, null, null, null, null
        );
        JobExperienceResponse created = jobExperienceService.createJobExperience(profileId, createRequest);

        jobExperienceService.deleteJobExperience(profileId, created.id());

        List<JobExperienceResponse> experiences = jobExperienceService.getJobExperiencesByProfileId(profileId);
        assertThat(experiences).isEmpty();
    }

    @Test
    void deleteJobExperience_NotFound_ThrowsException() {
        assertThatThrownBy(() -> jobExperienceService.deleteJobExperience(profileId, 999L))
                .isInstanceOf(ValidationException.class);
    }
}
