package com.interviewme.aichat.ledger;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link AiLedgerExportProperties} only when the flag is on, so a flag-off boot (the shipped default)
 * binds nothing and validates nothing of the ledger settings.
 */
@Configuration
@ConditionalOnProperty(prefix = AiLedgerExportProperties.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AiLedgerExportProperties.class)
public class AiLedgerExportConfiguration {
}
