package com.interviewme.config.llmfake;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.info.Info;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 037 — verifies {@link LlmModeInfoContributor} translates the
 * {@code app.test.llm-fake.enabled} flag into the {@code llmMode}
 * actuator field. PROD asserts {@code real}; DEV asserts {@code fake}.
 */
class LlmModeInfoContributorTest {

    @Test
    void flagEnabled_reportsFake() {
        MockEnvironment env = new MockEnvironment().withProperty("app.test.llm-fake.enabled", "true");
        LlmModeInfoContributor contributor = new LlmModeInfoContributor(env);
        Info.Builder builder = new Info.Builder();

        contributor.contribute(builder);

        assertThat(builder.build().getDetails()).containsEntry("llmMode", "fake");
    }

    @Test
    void flagDisabled_reportsReal() {
        MockEnvironment env = new MockEnvironment().withProperty("app.test.llm-fake.enabled", "false");
        LlmModeInfoContributor contributor = new LlmModeInfoContributor(env);
        Info.Builder builder = new Info.Builder();

        contributor.contribute(builder);

        assertThat(builder.build().getDetails()).containsEntry("llmMode", "real");
    }

    @Test
    void flagAbsent_defaultsToReal() {
        MockEnvironment env = new MockEnvironment();
        LlmModeInfoContributor contributor = new LlmModeInfoContributor(env);
        Info.Builder builder = new Info.Builder();

        contributor.contribute(builder);

        assertThat(builder.build().getDetails()).containsEntry("llmMode", "real");
    }
}
