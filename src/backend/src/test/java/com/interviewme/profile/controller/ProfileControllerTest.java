package com.interviewme.profile.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.controller.ProfileController;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.model.User;
import com.interviewme.service.ProfileService;
import com.interviewme.service.PublicProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class ProfileControllerTest {

    @Mock
    private ProfileService profileService;

    @Mock
    private PublicProfileService publicProfileService;

    @InjectMocks
    private ProfileController profileController;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final Long TENANT_ID = 1L;
    private static final Long USER_ID = 100L;
    private static final Long PROFILE_ID = 50L;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(profileController).build();
        setAuthenticatedUser(USER_ID, "test@example.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void setAuthenticatedUser(Long userId, String email) {
        User mockUser = new User();
        mockUser.setId(userId);
        mockUser.setEmail(email);
        mockUser.setTenantId(TENANT_ID);
        mockUser.setPasswordHash("encoded");

        Authentication authentication =
                new UsernamePasswordAuthenticationToken(
                        mockUser, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private ProfileResponse mockProfileResponse(String fullName, String headline) {
        return new ProfileResponse(
                PROFILE_ID,
                TENANT_ID,
                USER_ID,
                fullName,
                headline,
                null,
                null,
                null,
                null,
                null,
                null,
                "test-slug",
                0,
                0L,
                Instant.now(),
                Instant.now(),
                0L,
                List.of(),
                List.of()
        );
    }

    @Test
    void createProfile_Success() throws Exception {
        CreateProfileRequest request = new CreateProfileRequest(
                "John Doe",
                "Senior Developer",
                "Bio here",
                "New York",
                List.of("English"),
                null,
                null,
                null
        );

        when(profileService.createProfile(any(), any(CreateProfileRequest.class), any()))
                .thenReturn(mockProfileResponse("John Doe", "Senior Developer"));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(post("/api/profiles")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.fullName").value("John Doe"))
                .andExpect(jsonPath("$.headline").value("Senior Developer"))
                .andExpect(jsonPath("$.userId").value(USER_ID));
    }

    @Test
    void createProfile_ValidationError() throws Exception {
        CreateProfileRequest request = new CreateProfileRequest(
                null, null, null, null, null, null, null, null
        );

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(post("/api/profiles")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getCurrentUserProfile_Success() throws Exception {
        when(profileService.getProfileByUserId(USER_ID))
                .thenReturn(mockProfileResponse("Jane Doe", "Developer"));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(get("/api/profiles/me").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Jane Doe"))
                .andExpect(jsonPath("$.userId").value(USER_ID));
    }

    @Test
    void updateProfile_Success() throws Exception {
        UpdateProfileRequest updateRequest = new UpdateProfileRequest(
                "Bob Smith Jr.",
                "Senior Engineer",
                null, null, null, null, null, null,
                0L
        );

        when(profileService.updateProfile(anyLong(), any(UpdateProfileRequest.class)))
                .thenReturn(mockProfileResponse("Bob Smith Jr.", "Senior Engineer"));

        mockMvc.perform(put("/api/profiles/" + PROFILE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Bob Smith Jr."))
                .andExpect(jsonPath("$.headline").value("Senior Engineer"));
    }

    @Test
    void deleteProfile_Success() throws Exception {
        mockMvc.perform(delete("/api/profiles/" + PROFILE_ID))
                .andExpect(status().isNoContent());
    }

    @Test
    void checkProfileExists_ReturnsTrue() throws Exception {
        when(profileService.profileExists(USER_ID)).thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(get("/api/profiles/exists").principal(auth))
                .andExpect(status().isOk())
                .andExpect(content().string("true"));
    }

    @Test
    void checkProfileExists_ReturnsFalse() throws Exception {
        // Authenticate as a different user (no profile)
        setAuthenticatedUser(999L, "other@example.com");
        when(profileService.profileExists(999L)).thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(get("/api/profiles/exists").principal(auth))
                .andExpect(status().isOk())
                .andExpect(content().string("false"));
    }

    // ── Spec 061 follow-up: owner locale ─────────────────────────────────────

    @Test
    void createProfile_passesTheRequestUiLanguageAsLocaleHint() throws Exception {
        CreateProfileRequest request = new CreateProfileRequest(
                "John Doe", "Senior Developer", null, null, null, null, null, null);
        when(profileService.createProfile(any(), any(CreateProfileRequest.class), any()))
                .thenReturn(mockProfileResponse("John Doe", "Senior Developer"));
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(post("/api/profiles")
                        .principal(auth)
                        .header("Accept-Language", "es")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        org.mockito.Mockito.verify(profileService)
                .createProfile(org.mockito.ArgumentMatchers.eq(USER_ID), any(CreateProfileRequest.class),
                        org.mockito.ArgumentMatchers.eq("es"));
    }

    @Test
    void updateOwnLocale_usesThePrincipalUserId() throws Exception {
        when(profileService.updateOwnLocale(USER_ID, "pt-BR")).thenReturn("pt-BR");
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(put("/api/profiles/me/locale")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locale\":\"pt-BR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locale").value("pt-BR"))
                .andExpect(jsonPath("$.updated").value(true));
    }

    @Test
    void updateOwnLocale_noProfileYet_reportsNotUpdated() throws Exception {
        when(profileService.updateOwnLocale(USER_ID, "es")).thenReturn(null);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(put("/api/profiles/me/locale")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locale\":\"es\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(false));
    }

    @Test
    void updateOwnLocale_blankLocale_isBadRequest() throws Exception {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        mockMvc.perform(put("/api/profiles/me/locale")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locale\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
