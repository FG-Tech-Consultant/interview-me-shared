package com.interviewme.config.llmfake;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 037 Phase 3 — proves that booting a real Spring {@link
 * org.springframework.context.ApplicationContext} with profile {@code prod}
 * AND {@code app.test.llm-fake.enabled=true} aborts boot with the
 * guardrail's expected {@link IllegalStateException}.
 *
 * <p>This complements {@link FakeLlmConfigurationGuardrailTest} (synthetic
 * {@code MockEnvironment}) by exercising the actual Spring lifecycle: the
 * {@code @PostConstruct} method runs inside a real bean container, the
 * {@code @ConditionalOnProperty} gate is evaluated by Spring (not us), and
 * Spring Boot itself translates the thrown exception into a hard boot
 * failure (no HTTP listener opens, non-zero exit if invoked from CLI).
 *
 * <p><b>R1 mitigation (PROD bleed):</b> if a future refactor breaks the
 * guardrail's ability to abort under {@code prod + flag=true}, this test
 * fails. The unit test alone could miss a regression where the {@code
 * @ConditionalOnProperty} stops firing — this integration test catches that.
 *
 * <p>We use a minimal {@link SpringBootApplication} stand-up
 * ({@link TestBootApp}) that component-scans only the {@code llmfake}
 * package so {@code @ConditionalOnProperty} is evaluated by the standard
 * Spring autoconfig pipeline. The {@code FakeLlmBehaviorFilter} is
 * excluded via a {@link ComponentScan.Filter} because servlet beans aren't
 * available in {@link WebApplicationType#NONE} mode. Datasource / JPA /
 * Liquibase autoconfig is excluded so the test does not need a database.
 */
class FakeLlmConfigurationProdGuardrailIntegrationTest {

    @Test
    void boot_withProdProfileAndFlagTrue_failsWithGuardrailException() {
        SpringApplication app = new SpringApplication(TestBootApp.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles("prod");
        app.setDefaultProperties(java.util.Map.of("app.test.llm-fake.enabled", "true"));

        assertThatThrownBy(() -> {
            try (ConfigurableApplicationContext ctx = app.run()) {
                throw new AssertionError("Boot did NOT fail — guardrail bypassed: " + ctx.getId());
            }
        })
            .satisfies(t -> {
                Throwable root = t;
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                assertThat(root).isInstanceOf(IllegalStateException.class);
                assertThat(root.getMessage())
                    .contains("Refusing to start")
                    .contains("prod")
                    .contains("gate duplo");
            });
    }

    @Test
    void boot_withDevProfileAndFlagTrue_succeeds() {
        SpringApplication app = new SpringApplication(TestBootApp.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles("dev");
        app.setDefaultProperties(java.util.Map.of("app.test.llm-fake.enabled", "true"));

        try (ConfigurableApplicationContext ctx = app.run()) {
            // Bean loaded under dev profile + flag=true (no PROD); guardrail silent.
            assertThat(ctx.getBeansOfType(FakeLlmConfiguration.class)).isNotEmpty();
        }
    }

    /**
     * Spec 053 S-012 — impl/spring-ai uses Spring AI NON-starter modules only. With the full
     * Boot auto-configuration pipeline running (as in this test), nothing may auto-create a
     * {@code ChatModel}, {@code EmbeddingModel} or {@code VectorStore}: every model on this
     * branch is built explicitly in {@code com.interviewme.aichat.springai.*}. A starter or
     * autoconfigure jar sneaking onto the classpath would fail this test.
     */
    @Test
    void boot_createsNoAutoConfiguredSpringAiBeans() throws Exception {
        SpringApplication app = new SpringApplication(TestBootApp.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles("dev");
        app.setDefaultProperties(java.util.Map.of(
            "app.test.llm-fake.enabled", "true",
            // Keys that a Spring AI starter would react to, if one were present.
            "spring.ai.openai.api-key", "sk-synthetic",
            "spring.ai.ollama.base-url", "http://127.0.0.1:1"));

        try (ConfigurableApplicationContext ctx = app.run()) {
            for (String type : java.util.List.of(
                    "org.springframework.ai.chat.model.ChatModel",
                    "org.springframework.ai.embedding.EmbeddingModel",
                    "org.springframework.ai.vectorstore.VectorStore",
                    "org.springframework.ai.chat.client.ChatClient$Builder")) {
                Class<?> cls = Class.forName(type);
                assertThat(ctx.getBeanNamesForType(cls)).as(type).isEmpty();
            }
            assertThat(ctx.getBeanDefinitionNames())
                .noneMatch(name -> name.toLowerCase(java.util.Locale.ROOT).contains("springframework.ai"));
        }
    }

    @SpringBootApplication(exclude = {
        DataSourceAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration.class,
    })
    @ComponentScan(
        basePackages = "com.interviewme.config.llmfake",
        excludeFilters = @ComponentScan.Filter(
            type = FilterType.ASSIGNABLE_TYPE,
            classes = FakeLlmBehaviorFilter.class
        )
    )
    static class TestBootApp {
    }
}
