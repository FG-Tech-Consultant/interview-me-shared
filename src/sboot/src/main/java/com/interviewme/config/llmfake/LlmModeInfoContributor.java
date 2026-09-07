package com.interviewme.config.llmfake;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Spec 037 — exposes whether the LLM-failure test harness is active to
 * {@code /actuator/info}.
 *
 * <p>Reads {@code app.test.llm-fake.enabled} (default {@code false}) and
 * contributes a single field:
 * <pre>{@code "llmMode": "fake" | "real"}</pre>
 *
 * <p><b>PROD:</b> flag defaults to false → {@code llmMode=real}. A regression
 * test in the e2e suite asserts PROD reports {@code real}.
 * <p><b>DEV:</b> {@code application-dev.yml} sets the flag to true →
 * {@code llmMode=fake}. The smoke spec asserts DEV reports {@code fake}.
 *
 * <p>Has NO bean dependency on {@link FakeLlmConfiguration} (which is
 * conditionally loaded), so this contributor is always registered and
 * always reports the correct mode regardless of profile.
 */
@Component
@RequiredArgsConstructor
public class LlmModeInfoContributor implements InfoContributor {

    private static final String FLAG = "app.test.llm-fake.enabled";

    private final Environment environment;

    @Override
    public void contribute(Info.Builder builder) {
        boolean fakeEnabled = environment.getProperty(FLAG, Boolean.class, Boolean.FALSE);
        builder.withDetail("llmMode", fakeEnabled ? "fake" : "real");
    }
}
