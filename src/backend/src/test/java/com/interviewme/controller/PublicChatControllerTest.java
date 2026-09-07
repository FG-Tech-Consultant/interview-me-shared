package com.interviewme.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.dto.QuotaInfo;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.consent.PolicyService;
import com.interviewme.consent.PolicyType;
import com.interviewme.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("PublicChatController")
class PublicChatControllerTest {

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private ChatService chatService;
    @Mock
    private ConsentAuditService consentAuditService;
    @Mock
    private PolicyService policyService;

    @InjectMocks
    private PublicChatController publicChatController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(publicChatController).build();
    }

    @Test
    @DisplayName("POST /messages - success when consent already recorded")
    void sendMessage_Success() throws Exception {
        UUID sessionToken = UUID.randomUUID();
        ChatRequest request = new ChatRequest("Hello, tell me about your experience", sessionToken, "vtok-1");
        ChatResponse response = new ChatResponse(
                "I have 5 years of experience...", sessionToken, 1L,
                new QuotaInfo(10, 9, false));

        when(consentAuditService.hasAnonChatConsent("vtok-1")).thenReturn(true);
        when(chatService.processMessage(eq("john-doe"), any(ChatRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/public/chat/john-doe/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("I have 5 years of experience..."))
                .andExpect(jsonPath("$.sessionToken").value(sessionToken.toString()))
                .andExpect(jsonPath("$.messageId").value(1));

        verify(chatService).processMessage(eq("john-doe"), any(ChatRequest.class));
    }

    @Test
    @DisplayName("POST /messages - 428 Precondition Required when consent missing (Spec 040)")
    void sendMessage_NoConsent_Returns428() throws Exception {
        ChatRequest request = new ChatRequest("Hello", null, "vtok-unconsented");
        when(consentAuditService.hasAnonChatConsent("vtok-unconsented")).thenReturn(false);

        mockMvc.perform(post("/api/public/chat/john-doe/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isPreconditionRequired());

        verifyNoInteractions(chatService);
    }

    @Test
    @DisplayName("POST /messages - validation fails on blank message")
    void sendMessage_BlankMessage() throws Exception {
        ChatRequest request = new ChatRequest("", null, null);

        mockMvc.perform(post("/api/public/chat/john-doe/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(chatService);
    }

    @Test
    @DisplayName("POST /messages - service exception propagates (past the consent gate)")
    void sendMessage_ServiceError() throws Exception {
        ChatRequest request = new ChatRequest("Hello", null, "vtok-1");

        when(consentAuditService.hasAnonChatConsent("vtok-1")).thenReturn(true);
        when(chatService.processMessage(eq("unknown-slug"), any(ChatRequest.class)))
                .thenThrow(new RuntimeException("Profile not found"));

        assertThrows(Exception.class, () ->
                mockMvc.perform(post("/api/public/chat/unknown-slug/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))));
    }

    @Test
    @DisplayName("POST /consent - records acceptance for current versions (Spec 040)")
    void acceptConsent_CurrentVersions_Ok() throws Exception {
        when(policyService.currentVersion(PolicyType.TERMS)).thenReturn(1);
        when(policyService.currentVersion(PolicyType.PRIVACY)).thenReturn(1);

        String body = "{\"visitorToken\":\"vtok-1\",\"termsVersion\":1,\"privacyVersion\":1}";

        mockMvc.perform(post("/api/public/chat/john-doe/consent")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(true))
                .andExpect(jsonPath("$.termsVersion").value(1))
                .andExpect(jsonPath("$.privacyVersion").value(1));

        verify(consentAuditService).recordExplicitAnonChatConsent(
                eq("vtok-1"), any(), any(), any(), any(), eq("profile_chat:john-doe"), eq(1), eq(1));
    }

    @Test
    @DisplayName("POST /consent - 409 when submitted version is stale (Spec 040)")
    void acceptConsent_StaleVersion_Returns409() throws Exception {
        when(policyService.currentVersion(PolicyType.TERMS)).thenReturn(2);
        when(policyService.currentVersion(PolicyType.PRIVACY)).thenReturn(1);

        String body = "{\"visitorToken\":\"vtok-1\",\"termsVersion\":1,\"privacyVersion\":1}";

        mockMvc.perform(post("/api/public/chat/john-doe/consent")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.accepted").value(false))
                .andExpect(jsonPath("$.termsVersion").value(2));

        verify(consentAuditService, never()).recordExplicitAnonChatConsent(
                anyString(), any(), any(), any(), any(), anyString(), anyInt(), anyInt());
    }
}
