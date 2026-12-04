package com.interviewme.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerAccessDeniedTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void preAuthorizeDenialMapsTo403() {
        AccessDeniedException ex = new AuthorizationDeniedException(
                "Access Denied", new AuthorizationDecision(false));

        ResponseEntity<Map<String, Object>> response = handler.handleAccessDeniedException(ex);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody()).containsEntry("status", 403);
    }

    @Test
    void accessDeniedHasDedicatedHandlerSoGenericHandlerDoesNotReturn500() throws Exception {
        Method method = GlobalExceptionHandler.class.getMethod(
                "handleAccessDeniedException", AccessDeniedException.class);

        assertThat(method.getAnnotation(ExceptionHandler.class).value())
                .containsExactly(AccessDeniedException.class);
    }
}
