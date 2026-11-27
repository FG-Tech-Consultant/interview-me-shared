package com.interviewme.aichat.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Spec 056 rule 2: flag OFF must stop the job from being scheduled, not only from sending. The runner registers the
 * same classes component scanning finds, plus {@code @EnableScheduling} as in {@code Application}.
 */
class AiLedgerExportFlagTest {

    @Configuration
    @EnableScheduling
    static class Scheduling {
    }

    // A real JdbcTemplate over a mock DataSource: any read from the database would touch the DataSource.
    private final DataSource dataSource = mock(DataSource.class);
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withBean(JdbcTemplate.class, () -> jdbc)
                .withUserConfiguration(Scheduling.class, AiLedgerExportConfiguration.class,
                        JdbcLlmUsageExportSource.class, JdbcAiLedgerCursorStore.class, AiLedgerExportJob.class);
    }

    private static int scheduledTasks(org.springframework.context.ApplicationContext ctx) {
        return ctx.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks().size();
    }

    @Test
    void defaultIsOff_noBeanNoScheduleNoRead() {
        runner().run(ctx -> {
            assertThat(ctx).doesNotHaveBean(AiLedgerExportJob.class);
            assertThat(ctx).doesNotHaveBean(JdbcLlmUsageExportSource.class);
            assertThat(ctx).doesNotHaveBean(JdbcAiLedgerCursorStore.class);
            assertThat(ctx).doesNotHaveBean(AiLedgerExportProperties.class);
            assertThat(scheduledTasks(ctx)).isZero();
        });
        verifyNoInteractions(dataSource);
    }

    @Test
    void explicitFalseIsOffEvenWithUrlAndKey() {
        runner().withPropertyValues(
                "interviewme.features.ai-ledger-export.enabled=false",
                "interviewme.features.ai-ledger-export.base-url=http://127.0.0.1:1/ai-ledger/",
                "interviewme.features.ai-ledger-export.api-key=ail_a_b").run(ctx -> {
            assertThat(ctx).doesNotHaveBean(AiLedgerExportJob.class);
            assertThat(scheduledTasks(ctx)).isZero();
        });
        verifyNoInteractions(dataSource);
    }

    @Test
    void flagOnSchedulesExactlyOneTask() {
        runner().withPropertyValues(
                "interviewme.features.ai-ledger-export.enabled=true",
                "interviewme.features.ai-ledger-export.base-url=http://127.0.0.1:1/ai-ledger/",
                "interviewme.features.ai-ledger-export.api-key=ail_a_b").run(ctx -> {
            assertThat(ctx).hasSingleBean(AiLedgerExportJob.class);
            assertThat(scheduledTasks(ctx)).isEqualTo(1);
        });
    }

    @Test
    void flagOnButNotConfiguredBootsAndReadsNothing() {
        runner().withPropertyValues("interviewme.features.ai-ledger-export.enabled=true").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(AiLedgerExportJob.class).execute()).isEmpty();
        });
        verifyNoInteractions(dataSource);
    }
}
