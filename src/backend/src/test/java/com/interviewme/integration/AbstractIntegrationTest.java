package com.interviewme.integration;

import org.junit.jupiter.api.Tag;
import com.interviewme.common.dto.ai.LlmClient;
import com.interviewme.common.dto.ai.LlmResponse;
import com.interviewme.common.util.TenantContext;
import com.interviewme.security.jwk.DatabaseJwkSource;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.ConfigurableJWTProcessor;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.hibernate.Filter;
import org.hibernate.Session;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;

@SpringBootTest(classes = AbstractIntegrationTest.TestApplication.class)
@ActiveProfiles("integration")
@Tag("docker")
public abstract class AbstractIntegrationTest {

    static final PostgreSQLContainer<?> postgres;

    static {
        postgres = new PostgreSQLContainer<>("pgvector/pgvector:0.8.6-pg18-bookworm") // exact tag (same image ID as :pg18), never floating
                .withDatabaseName("interviewme_test")
                .withUsername("test")
                .withPassword("test")
                .withInitScript("init-pgvector.sql");
        postgres.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @SpringBootApplication
    @EnableAsync
    @ComponentScan(basePackages = "com.interviewme")
    @EntityScan(basePackages = "com.interviewme")
    @EnableJpaRepositories(basePackages = "com.interviewme")
    @EnableTransactionManagement
    static class TestApplication {

        @Bean
        public PasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder(12);
        }

        @Bean
        public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
            return config.getAuthenticationManager();
        }

        @Bean
        public LlmClient llmClient() {
            return request -> new LlmResponse("test response", 10, 100L);
        }

        @Bean
        public JavaMailSender javaMailSender() {
            // Mock no-op mail sender for integration tests; SMTP autoconfig is unavailable.
            return new JavaMailSenderImpl();
        }

        // Async executors. Same reason as the OAuth2 beans below: AsyncConfig lives
        // in sboot, outside the backend test classpath, so nothing here defined
        // `taskExecutor` — and PublicChatController injects it by qualifier. Every
        // context-loading test in this module failed on that missing bean (129 of
        // them), invisible because CI runs `bootJar -x test`. Mirrors AsyncConfig,
        // including reindexExecutor: with only one Executor present, an unqualified
        // injection point would silently bind to the wrong pool.
        @Bean
        public Executor taskExecutor() {
            return Executors.newVirtualThreadPerTaskExecutor();
        }

        @Bean("reindexExecutor")
        public Executor reindexExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(1);
            executor.setMaxPoolSize(2);
            executor.setQueueCapacity(1000);
            executor.setThreadNamePrefix("test-reindex-");
            executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
            executor.initialize();
            return executor;
        }

        // OAuth2 JWT encoder/decoder beans. These live in the sboot module
        // (OAuth2JwtConfig) which is outside the backend test classpath, so
        // we mirror them here for integration tests that exercise OAuth2.
        @Bean
        public JwtEncoder jwtEncoder(DatabaseJwkSource jwkSource) {
            return new NimbusJwtEncoder(jwkSource);
        }

        @Bean
        public JwtDecoder jwtDecoder(DatabaseJwkSource jwkSource) {
            ConfigurableJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            processor.setJWSKeySelector(
                new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource));
            return new NimbusJwtDecoder(processor);
        }
    }

    @Aspect
    @Component
    static class TestTenantFilterAspect {

        @PersistenceContext
        private EntityManager entityManager;

        @Around("execution(* com.interviewme..repository..*(..))")
        public Object enableTenantFilter(ProceedingJoinPoint joinPoint) throws Throwable {
            Session session = entityManager.unwrap(Session.class);
            Long tenantId = TenantContext.getTenantId();
            if (tenantId != null) {
                Filter filter = session.enableFilter("tenantFilter");
                filter.setParameter("tenantId", tenantId);
            }
            try {
                return joinPoint.proceed();
            } finally {
                if (tenantId != null) {
                    session.disableFilter("tenantFilter");
                }
            }
        }
    }
}
