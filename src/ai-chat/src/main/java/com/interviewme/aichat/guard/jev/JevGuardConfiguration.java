package com.interviewme.aichat.guard.jev;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Spec 057 Lane D — binds {@link JevGuardProperties}; the client bean always exists (inert when unconfigured). */
@Configuration
@EnableConfigurationProperties(JevGuardProperties.class)
public class JevGuardConfiguration {
}
