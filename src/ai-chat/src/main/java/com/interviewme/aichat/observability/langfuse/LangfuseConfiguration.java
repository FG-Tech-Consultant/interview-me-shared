package com.interviewme.aichat.observability.langfuse;

import com.interviewme.aichat.observability.ContentMasker;
import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.NoopLlmObservability;
import com.interviewme.aichat.observability.ObservabilityErasure;
import com.interviewme.aichat.observability.Pseudonymizer;
import com.interviewme.aichat.service.LlmPricingService;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Wires Langfuse export, or the no-op when {@code langfuse.enabled} is false (the default).
 *
 * <p>The {@link SdkTracerProvider} is deliberately <em>not</em> registered as the global
 * OpenTelemetry instance and no auto-instrumentation agent is used: only the spans this app
 * creates on purpose (turn, retrieval, guardrails, generations, evaluation) reach Langfuse —
 * not every JDBC statement and HTTP call. That is both a cost decision (ClickHouse volume)
 * and a data-minimisation one (LGPD art. 6 III).
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(LangfuseProperties.class)
public class LangfuseConfiguration {

    @Configuration
    @ConditionalOnProperty(prefix = "langfuse", name = "enabled", havingValue = "false", matchIfMissing = true)
    static class Disabled {

        @Bean
        LlmObservability llmObservability() {
            return NoopLlmObservability.INSTANCE;
        }

        @Bean
        ObservabilityErasure observabilityErasure() {
            return ObservabilityErasure.NOOP;
        }
    }

    @Configuration
    @ConditionalOnProperty(prefix = "langfuse", name = "enabled", havingValue = "true")
    static class Enabled {

        @Bean(destroyMethod = "close")
        SdkTracerProvider langfuseTracerProvider(LangfuseProperties props) {
            if (isBlank(props.getPublicKey()) || isBlank(props.getSecretKey())) {
                throw new IllegalStateException("langfuse.enabled=true requires LANGFUSE_PUBLIC_KEY and LANGFUSE_SECRET_KEY");
            }
            OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(LangfuseApiClient.stripTrailingSlash(props.getHost()) + "/api/public/otel/v1/traces")
                .addHeader("Authorization", LangfuseApiClient.basicAuth(props.getPublicKey(), props.getSecretKey()))
                // Without it v4 buffers OTLP data for ~10–15 min before it shows up.
                .addHeader("x-langfuse-ingestion-version", "4")
                .setTimeout(Duration.ofMillis(props.getExportTimeoutMs()))
                .build();
            Resource resource = Resource.getDefault().merge(Resource.create(Attributes.of(
                AttributeKey.stringKey("service.name"), "interview-me",
                AttributeKey.stringKey("deployment.environment.name"), String.valueOf(props.getEnvironment()))));
            log.info("Langfuse export ENABLED host={} environment={} captureContent={} sampleRate={}",
                props.getHost(), props.getEnvironment(), props.getCaptureContent(), props.getSampleRate());
            return SdkTracerProvider.builder()
                .setResource(resource)
                .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(props.getSampleRate())))
                .addSpanProcessor(BatchSpanProcessor.builder(exporter)
                    .setScheduleDelay(Duration.ofMillis(props.getScheduleDelayMs()))
                    .setMaxQueueSize(2048)
                    .build())
                .build();
        }

        @Bean
        Pseudonymizer langfusePseudonymizer(LangfuseProperties props) {
            return new Pseudonymizer(props.getPseudonymKey());
        }

        @Bean
        LangfuseApiClient langfuseApiClient(LangfuseProperties props) {
            return new LangfuseApiClient(props);
        }

        @Bean
        LlmObservability llmObservability(SdkTracerProvider langfuseTracerProvider, LangfuseProperties props,
                                          Pseudonymizer langfusePseudonymizer, LlmPricingService pricingService,
                                          LangfuseApiClient langfuseApiClient) {
            Tracer tracer = langfuseTracerProvider.get("com.interviewme.llm");
            ContentMasker masker = new ContentMasker(props.getCaptureContent(), props.getMaxContentChars());
            return new LangfuseObservability(tracer, props, masker, langfusePseudonymizer, pricingService,
                langfuseApiClient);
        }

        /**
         * The erasure worker owns a private single-thread executor (not a bean: an
         * {@code Executor} bean would make Boot back off its own task executor).
         */
        @Bean(destroyMethod = "close")
        LangfuseErasure observabilityErasure(LangfuseApiClient langfuseApiClient,
                                             Pseudonymizer langfusePseudonymizer) {
            ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "langfuse-erasure");
                t.setDaemon(true);
                return t;
            });
            return new LangfuseErasure(langfuseApiClient, langfusePseudonymizer, executor);
        }

        @Bean
        LangfuseRetentionPurge langfuseRetentionPurge(LangfuseApiClient langfuseApiClient, LangfuseProperties props) {
            return new LangfuseRetentionPurge(langfuseApiClient, props.getRetentionDays());
        }

        private static boolean isBlank(String s) {
            return s == null || s.isBlank();
        }
    }
}
