package com.interviewme.config.llmfake;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Spec 037 — guardrail configuration for the LLM-failure test harness.
 *
 * <p>{@link ConditionalOnProperty} ensures this configuration only loads when
 * the global flag {@code app.test.llm-fake.enabled=true}. In PROD (default false)
 * neither this class nor {@link FakeLlmBehaviorFilter} are constructed.
 *
 * <p><b>PROD-bleed defense (single layer, sufficient per Amendment 2026-05-08):</b>
 * if Spring profile {@code prod} is active AND this configuration loaded (meaning
 * the flag was somehow set to true in PROD), {@link #guardrailAgainstProd()}
 * throws {@link IllegalStateException} which Spring Boot translates into a hard
 * boot failure — non-zero exit, no HTTP listener opens, no silent bleed.
 */
@Configuration
@ConditionalOnProperty(name = "app.test.llm-fake.enabled", havingValue = "true")
@Slf4j
public class FakeLlmConfiguration {

    private final Environment environment;

    public FakeLlmConfiguration(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    void guardrailAgainstProd() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            String msg = "Refusing to start: app.test.llm-fake.enabled=true MUST NEVER be active "
                + "with the prod profile. PROD-bleed guardrail (gate duplo) — abort boot.";
            log.error(msg);
            throw new IllegalStateException(msg);
        }
        log.info("FakeLlmConfiguration loaded — flag enabled, prod profile NOT active. "
            + "Active profiles: {}", String.join(",", environment.getActiveProfiles()));
    }
}
