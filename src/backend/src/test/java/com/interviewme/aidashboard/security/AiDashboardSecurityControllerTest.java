package com.interviewme.aidashboard.security;

import com.interviewme.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiDashboardSecurityControllerTest {

    private final AiDashboardSecurityService service = mock(AiDashboardSecurityService.class);
    private final JevReplayService replay = mock(JevReplayService.class);
    private final com.interviewme.aichat.service.LlmTelemetryService telemetry =
        mock(com.interviewme.aichat.service.LlmTelemetryService.class);
    private final AiDashboardSecurityController controller =
        new AiDashboardSecurityController(service, replay, telemetry);

    private static User user(String role) {
        User u = new User();
        u.setRole(role);
        u.setTenantId(42L);
        return u;
    }

    @Test
    void anonymousIs401() {
        assertThat(controller.security(null, 30).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(service, never()).build(anyLong(), anyInt());
    }

    @Test
    void nonAdminIs403() {
        assertThat(controller.security(user("USER"), 30).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(service, never()).build(anyLong(), anyInt());
    }

    @Test
    void adminGetsThePayloadForItsTenant() {
        SecurityDashboardResponse body = new SecurityDashboardResponse(30, "tenant", OffsetDateTime.now(),
            List.of(), false, List.of(), List.of(), null, null, List.of(), null, null);
        when(service.build(42L, 30)).thenReturn(body);

        ResponseEntity<SecurityDashboardResponse> res = controller.security(user("ADMIN"), 30);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isSameAs(body);
    }

    @Test
    void daysAreClampedTo1Through365() {
        assertThat(AiDashboardSecurityService.clampDays(0)).isEqualTo(1);
        assertThat(AiDashboardSecurityService.clampDays(-5)).isEqualTo(1);
        assertThat(AiDashboardSecurityService.clampDays(30)).isEqualTo(30);
        assertThat(AiDashboardSecurityService.clampDays(9999)).isEqualTo(365);
    }

    private static JevReplayService.Status replayStatus(boolean configured) {
        return new JevReplayService.Status(configured, configured, 365, 10, 0, 0, 0, 0, null, null, false);
    }

    @Test
    void jevReplayIsPlatformAdminOnly() {
        assertThat(controller.startJevReplay(null, 365, 5000, false, 2).getStatusCode())
            .isEqualTo(HttpStatus.UNAUTHORIZED);
        when(telemetry.canUsePlatformScope(42L)).thenReturn(false);
        assertThat(controller.startJevReplay(user("ADMIN"), 365, 5000, false, 2).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.jevReplayStatus(user("ADMIN")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(replay, never()).start(anyInt(), anyInt(), anyBoolean(), anyInt());
    }

    @Test
    void jevReplayStartsForPlatformAdminAnd409WithoutKey() {
        when(telemetry.canUsePlatformScope(42L)).thenReturn(true);
        when(replay.start(365, 5000, false, 2)).thenReturn(replayStatus(true));
        assertThat(controller.startJevReplay(user("ADMIN"), 365, 5000, false, 2).getStatusCode())
            .isEqualTo(HttpStatus.ACCEPTED);
        when(replay.start(365, 5000, false, 2)).thenReturn(replayStatus(false));
        assertThat(controller.startJevReplay(user("ADMIN"), 365, 5000, false, 2).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
    }
}
