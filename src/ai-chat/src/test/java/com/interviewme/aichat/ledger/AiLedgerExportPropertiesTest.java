package com.interviewme.aichat.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiLedgerExportPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(AiLedgerExportProperties.class)
    static class Cfg {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Cfg.class);

    @Test
    void emptyEnvironmentGivesOffAndDefaults() {
        // application.yml resolves "${VAR:}" to the empty string when the variable is unset.
        runner.withPropertyValues(
                "interviewme.features.ai-ledger-export.enabled=false",
                "interviewme.features.ai-ledger-export.base-url=",
                "interviewme.features.ai-ledger-export.api-key=",
                "interviewme.features.ai-ledger-export.batch-size=",
                "interviewme.features.ai-ledger-export.timeout-seconds=").run(ctx -> {
            AiLedgerExportProperties p = ctx.getBean(AiLedgerExportProperties.class);
            assertThat(p.enabled()).isFalse();
            assertThat(p.configured()).isFalse();
            assertThat(p.batchSize()).isEqualTo(200);
            assertThat(p.timeoutSeconds()).isEqualTo(10);
        });
    }

    @Test
    void configuredNeedsBothUrlAndKey() {
        assertThat(new AiLedgerExportProperties(true, "http://h/ai-ledger/", "", null, null).configured()).isFalse();
        assertThat(new AiLedgerExportProperties(true, "", "ail_x_y", null, null).configured()).isFalse();
        assertThat(new AiLedgerExportProperties(true, " http://h/ai-ledger/ ", " ail_x_y ", 50, 5).configured()).isTrue();
    }

    @Test
    void batchSizeIsBoundedByTheLedgerLimit() {
        assertThatThrownBy(() -> new AiLedgerExportProperties(true, "", "", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiLedgerExportProperties(true, "", "", 501, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AiLedgerExportProperties(true, "", "", 500, null).batchSize()).isEqualTo(500);
    }

    @Test
    void toStringNeverPrintsTheKey() {
        String text = new AiLedgerExportProperties(true, "http://h/ai-ledger/", "ail_secretprefix_verysecret", null, null)
                .toString();
        assertThat(text).doesNotContain("secret").contains("apiKey=***");
    }
}
