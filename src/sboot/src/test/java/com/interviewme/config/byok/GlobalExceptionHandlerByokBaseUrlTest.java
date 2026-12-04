package com.interviewme.config.byok;

import com.interviewme.byok.service.ByokBaseUrlNotAllowedException;
import com.interviewme.config.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerByokBaseUrlTest {

    @Test
    void disallowedByokBaseUrl_mapsTo400() {
        ResponseEntity<Map<String, Object>> response = new GlobalExceptionHandler()
            .handleByokBaseUrlNotAllowed(new ByokBaseUrlNotAllowedException("customBaseUrl must use https"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).containsEntry("code", "BYOK_BASE_URL_NOT_ALLOWED")
            .containsEntry("status", 400);
    }
}
