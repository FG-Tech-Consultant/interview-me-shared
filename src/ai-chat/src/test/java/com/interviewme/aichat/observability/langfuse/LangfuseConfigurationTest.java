package com.interviewme.aichat.observability.langfuse;

import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.NoopLlmObservability;
import com.interviewme.aichat.observability.ObservabilityErasure;
import com.interviewme.aichat.service.LlmPricingService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * impl/langfuse — wiring: off by default (no OTel SDK object at all), on only with keys and
 * a pseudonym key. Starts a bare Spring context; nothing is exported (no span is created).
 */
class LangfuseConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(LangfuseConfiguration.class)
        .withBean(LlmPricingService.class, () -> mock(LlmPricingService.class));

    @Test
    void disabledByDefault_wiresTheNoopAndNoExporter() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(LlmObservability.class)).isSameAs(NoopLlmObservability.INSTANCE);
            assertThat(ctx.getBean(ObservabilityErasure.class)).isSameAs(ObservabilityErasure.NOOP);
            assertThat(ctx).doesNotHaveBean(io.opentelemetry.sdk.trace.SdkTracerProvider.class);
            assertThat(ctx).doesNotHaveBean(LangfuseApiClient.class);
        });
    }

    @Test
    void enabled_wiresLangfuse() {
        runner.withPropertyValues(
                "langfuse.enabled=true",
                "langfuse.host=http://127.0.0.1:3100",
                "langfuse.public-key=pk-lf-test",
                "langfuse.secret-key=sk-lf-test",
                "langfuse.pseudonym-key=test-key-test-key-test-key-test-key-0001")
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx.getBean(LlmObservability.class)).isInstanceOf(LangfuseObservability.class);
                assertThat(ctx.getBean(ObservabilityErasure.class)).isInstanceOf(LangfuseErasure.class);
                assertThat(ctx).hasSingleBean(LangfuseRetentionPurge.class);
            });
    }

    @Test
    void enabledWithoutPseudonymKey_refusesToStart() {
        runner.withPropertyValues(
                "langfuse.enabled=true",
                "langfuse.public-key=pk-lf-test",
                "langfuse.secret-key=sk-lf-test")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void enabledWithoutApiKeys_refusesToStart() {
        runner.withPropertyValues(
                "langfuse.enabled=true",
                "langfuse.pseudonym-key=test-key-test-key-test-key-test-key-0001")
            .run(ctx -> assertThat(ctx).hasFailed());
    }
}
