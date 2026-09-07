package com.interviewme.exception;

import com.interviewme.billing.exception.InsufficientBalanceException;
import com.interviewme.controller.OAuth2AuthorizeController;
import com.interviewme.controller.OAuth2RevokeController;
import com.interviewme.controller.OAuth2TokenController;
import com.interviewme.controller.Oauth2AuditController;
import com.interviewme.controller.PublicApiController;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RFC 7807 problem-details handler scoped to the OAuth2-protected public API
 * surface ({@link PublicApiController}) and the token endpoint
 * ({@link OAuth2TokenController}). Stack traces, internal entity class names,
 * and DB error messages are NEVER returned to API clients — sanitized
 * <code>detail</code> only. Error categories follow the spec error contract
 * documented in <code>specs/015-public-apis-oauth2/spec.md</code>.
 */
@RestControllerAdvice(assignableTypes = {
    PublicApiController.class,
    OAuth2TokenController.class,
    OAuth2AuthorizeController.class,
    OAuth2RevokeController.class,
    Oauth2AuditController.class
})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class PublicApiExceptionHandler {

    private static final String PROBLEM_BASE = "https://apps.fhgomes.com/interviewme-app/problems/";

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        log.info("Public API access denied path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.FORBIDDEN,
            "Forbidden",
            ex.getMessage(),
            PROBLEM_BASE + "forbidden",
            request);
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ProblemDetail> handleBadCredentials(
            BadCredentialsException ex, HttpServletRequest request) {
        log.info("Public API auth failure path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.UNAUTHORIZED,
            "Unauthorized",
            "Invalid client credentials",
            PROBLEM_BASE + "unauthorized",
            request);
        problem.setProperty("error", "invalid_client");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    /**
     * RFC 6749 §5.2 — requested scope wider than registered. 400, NOT 401.
     */
    @ExceptionHandler(OAuth2InvalidScopeException.class)
    public ResponseEntity<ProblemDetail> handleInvalidScope(
            OAuth2InvalidScopeException ex, HttpServletRequest request) {
        log.info("OAuth2 invalid_scope path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Invalid Scope",
            ex.getMessage(),
            PROBLEM_BASE + "invalid-scope",
            request);
        problem.setProperty("error", "invalid_scope");
        problem.setProperty("error_description", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    /**
     * RFC 6749 §5.2 — unknown grant_type. Returns 400 with informative body
     * (empty 400 bodies break clients that surface error_description to users).
     */
    @ExceptionHandler(OAuth2UnsupportedGrantTypeException.class)
    public ResponseEntity<ProblemDetail> handleUnsupportedGrantType(
            OAuth2UnsupportedGrantTypeException ex, HttpServletRequest request) {
        log.info("OAuth2 unsupported_grant_type path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Unsupported Grant Type",
            ex.getMessage(),
            PROBLEM_BASE + "unsupported-grant-type",
            request);
        problem.setProperty("error", "unsupported_grant_type");
        problem.setProperty("error_description", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    /**
     * RFC 6749 §5.2 invalid_grant — code already consumed, expired, PKCE
     * verifier mismatch, refresh token revoked or reuse-detected. 400.
     */
    @ExceptionHandler(OAuth2InvalidGrantException.class)
    public ResponseEntity<ProblemDetail> handleInvalidGrant(
            OAuth2InvalidGrantException ex, HttpServletRequest request) {
        log.info("OAuth2 invalid_grant path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Invalid Grant",
            ex.getMessage(),
            PROBLEM_BASE + "invalid-grant",
            request);
        problem.setProperty("error", "invalid_grant");
        problem.setProperty("error_description", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    /** RFC 6749 §5.2 invalid_request — malformed token request. 400. */
    @ExceptionHandler(OAuth2InvalidRequestException.class)
    public ResponseEntity<ProblemDetail> handleInvalidRequest(
            OAuth2InvalidRequestException ex, HttpServletRequest request) {
        log.info("OAuth2 invalid_request path={} message={}", request.getRequestURI(), ex.getMessage());
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Invalid Request",
            ex.getMessage(),
            PROBLEM_BASE + "invalid-request",
            request);
        problem.setProperty("error", "invalid_request");
        problem.setProperty("error_description", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    public ResponseEntity<ProblemDetail> handleMissingParam(
            org.springframework.web.bind.MissingServletRequestParameterException ex,
            HttpServletRequest request) {
        String detail = "Required parameter '" + ex.getParameterName() + "' is missing";
        log.info("OAuth2 invalid_request path={} message={}", request.getRequestURI(), detail);
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Invalid Request",
            detail,
            PROBLEM_BASE + "invalid-request",
            request);
        problem.setProperty("error", "invalid_request");
        problem.setProperty("error_description", detail);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(InsufficientBalanceException.class)
    public ResponseEntity<ProblemDetail> handleInsufficientBalance(
            InsufficientBalanceException ex, HttpServletRequest request) {
        log.info("Public API wallet block path={} required={} available={}",
            request.getRequestURI(), ex.getRequired(), ex.getAvailable());
        ProblemDetail problem = problem(
            HttpStatus.PAYMENT_REQUIRED,
            "Payment Required",
            "Insufficient credits for this operation",
            PROBLEM_BASE + "insufficient-credits",
            request);
        problem.setProperty("required", ex.getRequired());
        problem.setProperty("available", ex.getAvailable());
        return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(
            EntityNotFoundException ex, HttpServletRequest request) {
        ProblemDetail problem = problem(
            HttpStatus.NOT_FOUND,
            "Not Found",
            ex.getMessage(),
            PROBLEM_BASE + "not-found",
            request);
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult().getAllErrors().forEach(error -> {
            if (error instanceof FieldError fe) {
                fieldErrors.put(fe.getField(), fe.getDefaultMessage());
            }
        });
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Validation failed",
            "Request body failed validation",
            PROBLEM_BASE + "validation-failed",
            request);
        problem.setProperty("fieldErrors", fieldErrors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler({IllegalArgumentException.class, ConstraintViolationException.class})
    public ResponseEntity<ProblemDetail> handleBadRequest(
            Exception ex, HttpServletRequest request) {
        ProblemDetail problem = problem(
            HttpStatus.BAD_REQUEST,
            "Bad Request",
            ex.getMessage(),
            PROBLEM_BASE + "bad-request",
            request);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(
            Exception ex, HttpServletRequest request) {
        // Log full trace internally — never echo it to the client.
        log.error("Public API unexpected error path={} type={}",
            request.getRequestURI(), ex.getClass().getSimpleName(), ex);
        ProblemDetail problem = problem(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Internal Server Error",
            "An unexpected error occurred",
            PROBLEM_BASE + "internal-error",
            request);
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem);
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail,
                                  String type, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail == null ? title : detail);
        problem.setTitle(title);
        problem.setType(URI.create(type));
        problem.setInstance(URI.create(request.getRequestURI()));
        return problem;
    }
}
