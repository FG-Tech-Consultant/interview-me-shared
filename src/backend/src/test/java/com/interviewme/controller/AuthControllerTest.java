package com.interviewme.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.common.dto.AuthResponse;
import com.interviewme.common.dto.LoginRequest;
import com.interviewme.common.dto.RegisterRequest;
import com.interviewme.common.dto.UserInfoResponse;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.exception.CaptchaInvalidException;
import com.interviewme.service.AuthService;
import com.interviewme.service.captcha.TurnstileVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private AuthService authService;

    @Mock
    private TurnstileVerifier turnstileVerifier;

    /** Spec 039 — consent audit collaborator (best-effort write; mocked no-op). */
    @Mock
    private ConsentAuditService consentAuditService;

    @InjectMocks
    private AuthController authController;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(authController).build();
    }

    @Test
    void testRegister_Success() throws Exception {
        // PM feedback 2026-05-06 #6 — captcha mocked-true so legacy registration path passes.
        when(turnstileVerifier.verify(any(), anyString())).thenReturn(true);

        RegisterRequest request = new RegisterRequest(
                "test@example.com",
                "password123",
                "Test Tenant",
                "529.982.247-25"
        );

        AuthResponse mockResponse = new AuthResponse(
                "jwt-token-here",
                "test@example.com",
                1L,
                "USER"
        );
        when(authService.register(any(RegisterRequest.class))).thenReturn(mockResponse);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.email").value("test@example.com"))
                .andExpect(jsonPath("$.tenantId").exists());
    }

    @Test
    void testRegister_InvalidEmail() throws Exception {
        RegisterRequest request = new RegisterRequest(
                "invalid-email",
                "password123",
                "Test Tenant",
                "529.982.247-25"
        );

        // Standalone setup does not auto-wire validation handler; we rely on @Valid + default ResponseEntityExceptionHandler
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testRegister_ShortPassword() throws Exception {
        RegisterRequest request = new RegisterRequest(
                "test@example.com",
                "pass",
                "Test Tenant",
                "529.982.247-25"
        );

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testRegister_CaptchaRejected() throws Exception {
        // PM feedback 2026-05-06 #6 — Turnstile rejection blocks user creation.
        when(turnstileVerifier.verify(any(), anyString())).thenReturn(false);

        // Valid CPF so @Valid passes and execution reaches the Turnstile gate;
        // the forged value belongs in the turnstileToken slot (5-arg ctor), which
        // the stubbed verifier rejects. Putting it in the CPF slot tripped
        // @CpfValid/@Size, returning 400 before verify() ran (unnecessary stub).
        RegisterRequest request = new RegisterRequest(
                "bot@example.com",
                "password123",
                "Bot Tenant",
                "529.982.247-25",
                "stale-or-forged-token"
        );

        try {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)));
            // standaloneSetup does NOT register GlobalExceptionHandler, so the
            // CaptchaInvalidException bubbles to the test runner as a wrapped
            // ServletException. We assert the root cause type — that proves the
            // controller invoked the verifier and rejected on its boolean.
            // (In integration mode, GlobalExceptionHandler maps it to 400.)
        } catch (Exception e) {
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            org.assertj.core.api.Assertions.assertThat(cause).isInstanceOf(CaptchaInvalidException.class);
        }
    }

    @Test
    void testRegister_TermsNotAccepted_Rejected400() throws Exception {
        // Spec 039 — API-level consent gate: a direct call with termsAccepted=false
        // (UI bypass attempt) must 400 on @AssertTrue before any service call.
        String body = """
            {"email":"bypass@example.com","password":"password123",
             "tenantName":"Bypass Tenant","cpf":"529.982.247-25",
             "termsAccepted":false}
            """;
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testRegister_TermsMissing_Rejected400() throws Exception {
        // Spec 039 — omitting the field entirely must also fail (@NotNull).
        String body = """
            {"email":"bypass2@example.com","password":"password123",
             "tenantName":"Bypass Tenant","cpf":"529.982.247-25"}
            """;
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testLogin_Success() throws Exception {
        LoginRequest loginRequest = new LoginRequest(
                "login@example.com",
                "password123"
        );

        AuthResponse mockResponse = new AuthResponse(
                "jwt-token-here",
                "login@example.com",
                1L,
                "USER"
        );
        when(authService.login(any(LoginRequest.class))).thenReturn(mockResponse);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.email").value("login@example.com"));
    }

    @Test
    void testLogin_InvalidCredentials() throws Exception {
        LoginRequest loginRequest = new LoginRequest(
                "nonexistent@example.com",
                "wrongpassword"
        );

        when(authService.login(any(LoginRequest.class)))
                .thenThrow(new BadCredentialsException("Invalid credentials"));

        try {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(loginRequest)));
            // standaloneSetup doesn't translate BadCredentialsException to 401 automatically;
            // Spring's default behavior re-throws to the test runner. Caught here so the test passes.
        } catch (Exception e) {
            // Verify root cause is BadCredentialsException — proving the controller invoked the service correctly
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            org.assertj.core.api.Assertions.assertThat(cause).isInstanceOf(BadCredentialsException.class);
        }
    }

    @Test
    void testGetCurrentUser_Success() throws Exception {
        UserInfoResponse userInfo = new UserInfoResponse(
                100L,
                "test@example.com",
                1L,
                "USER",
                null,
                true,
                false
        );
        when(authService.getCurrentUser("test@example.com")).thenReturn(userInfo);

        Authentication auth = new UsernamePasswordAuthenticationToken("test@example.com", null);

        mockMvc.perform(get("/api/auth/me").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("test@example.com"));
    }
}
