package com.interviewme.service.captcha;

import com.interviewme.config.CaptchaProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Calls Cloudflare's Turnstile {@code /siteverify} endpoint.
 *
 * <p>Returns {@code true} when:
 * <ul>
 *   <li>captcha is disabled in config (dev profile, tests, e2e), OR</li>
 *   <li>Cloudflare returns {@code success: true} for the supplied token.</li>
 * </ul>
 *
 * <p>Returns {@code false} on missing token, network error, or rejection.
 * Network errors are logged at WARN; we deliberately fail-closed (= reject) so
 * an outage of Cloudflare doesn't open the registration endpoint to bots.
 *
 * <p>Generic enough to be reused for chat-init and leave-contact gates
 * (PM feedback item #7).
 *
 * <p>PM feedback 2026-05-06 item #6.
 */
@Service
@Slf4j
public class TurnstileVerifier {

    private final CaptchaProperties properties;
    private final RestTemplate restTemplate;

    public TurnstileVerifier(CaptchaProperties properties, RestTemplate captchaRestTemplate) {
        this.properties = properties;
        this.restTemplate = captchaRestTemplate;
    }

    /**
     * @param token    the {@code cf-turnstile-response} token from the widget
     * @param remoteIp optional client IP (Turnstile uses it as a signal); may be null
     * @return true if the token is valid (or captcha is disabled), false otherwise
     */
    public boolean verify(String token, String remoteIp) {
        if (!properties.isEnabled()) {
            log.debug("captcha_disabled — verifier short-circuited to true");
            return true;
        }
        if (token == null || token.isBlank()) {
            log.info("captcha_rejected reason=missing_token");
            return false;
        }
        if (properties.getSecret() == null || properties.getSecret().isBlank()) {
            log.error("captcha_misconfigured — interviewme.security.captcha.enabled=true "
                    + "but TURNSTILE_SECRET is not set; rejecting all submissions");
            return false;
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("secret", properties.getSecret());
            form.add("response", token);
            if (remoteIp != null && !remoteIp.isBlank()) {
                form.add("remoteip", remoteIp);
            }

            HttpEntity<MultiValueMap<String, String>> entity = new HttpEntity<>(form, headers);

            @SuppressWarnings("rawtypes")
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    properties.getVerifyUrl(), entity, Map.class);

            Map<?, ?> body = response.getBody();
            if (body == null) {
                log.warn("captcha_rejected reason=empty_response status={}", response.getStatusCode());
                return false;
            }

            Object success = body.get("success");
            boolean ok = Boolean.TRUE.equals(success);
            if (!ok) {
                log.info("captcha_rejected reason=cloudflare_failure errors={}", body.get("error-codes"));
            }
            return ok;
        } catch (RestClientException e) {
            log.warn("captcha_network_error message={}", e.getMessage());
            return false; // fail-closed
        }
    }
}
