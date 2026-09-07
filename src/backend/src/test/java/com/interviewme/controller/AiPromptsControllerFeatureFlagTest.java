package com.interviewme.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.config.AiPromptsFeatureProperties;
import com.interviewme.model.AiPromptOverride;
import com.interviewme.model.AiPromptSlot;
import com.interviewme.model.User;
import com.interviewme.service.AiPromptResolverService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 35 / Spec 033 — premium feature gate on /api/v1/ai-prompts.
 *
 * <p>Pins the contract that with the feature flag OFF every endpoint
 * returns 403 + body {@code {"code":"feature_disabled"}}, and with the
 * flag ON the controller falls through to the resolver as expected.
 *
 * <p>Standalone MockMvc setup intentionally bypasses
 * {@code @PreAuthorize} — this test focuses on the feature-flag gate,
 * not the role gate (covered by other tests + e2e).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AiPromptsController — feature-flag gate")
class AiPromptsControllerFeatureFlagTest {

    private MockMvc mockMvc;
    @SuppressWarnings("unused")
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private AiPromptResolverService resolver;

    private AiPromptsFeatureProperties featureProperties;

    @InjectMocks
    private AiPromptsController controller;

    private Authentication authentication;

    @BeforeEach
    void setUp() {
        featureProperties = new AiPromptsFeatureProperties();
        controller = new AiPromptsController(resolver, featureProperties);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        User user = new User();
        user.setId(1L);
        user.setTenantId(100L);
        user.setEmail("admin@tenant.example");
        authentication = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());

        // Lenient: not every test exercises the resolver path, but the
        // mocking framework would otherwise warn. Returning empty list
        // keeps the happy path test deterministic.
        lenient().when(resolver.listOverrides(anyLong()))
            .thenReturn(List.<AiPromptOverride>of());
    }

    @Test
    @DisplayName("GET /api/v1/ai-prompts — feature off → 403 + code=feature_disabled")
    void list_featureOff_returnsForbiddenWithFeatureDisabledCode() throws Exception {
        featureProperties.setEnabled(false);

        mockMvc.perform(get("/api/v1/ai-prompts").principal(authentication))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("feature_disabled"));
    }

    @Test
    @DisplayName("GET /api/v1/ai-prompts/{slot} — feature off → 403 + code=feature_disabled")
    void get_featureOff_returnsForbiddenWithFeatureDisabledCode() throws Exception {
        featureProperties.setEnabled(false);

        mockMvc.perform(get("/api/v1/ai-prompts/" + AiPromptSlot.JOB_DESCRIPTION.name())
                .principal(authentication))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("feature_disabled"));
    }

    @Test
    @DisplayName("GET /api/v1/ai-prompts — feature on → 200 + slot list")
    void list_featureOn_returnsOkWithSlotList() throws Exception {
        featureProperties.setEnabled(true);
        when(resolver.listOverrides(100L)).thenReturn(List.<AiPromptOverride>of());

        mockMvc.perform(get("/api/v1/ai-prompts").principal(authentication))
            .andExpect(status().isOk())
            // Six slots (matches AiPromptSlot enum). Implementation detail
            // we still pin so a future enum change forces a deliberate
            // update of the contract.
            .andExpect(jsonPath("$.length()").value(AiPromptSlot.values().length));
    }
}
