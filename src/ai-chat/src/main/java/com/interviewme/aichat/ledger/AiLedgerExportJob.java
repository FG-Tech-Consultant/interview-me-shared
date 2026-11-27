package com.interviewme.aichat.ledger;

import io.github.fhgomes.fhgkit.llm.ledger.LedgerClient;
import io.github.fhgomes.fhgkit.llm.ledger.LedgerClientConfig;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursorStore;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportRunResult;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportSource;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExporterConfig;
import io.github.fhgomes.fhgkit.llm.ledger.export.LedgerExporter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Every 5 minutes, one pass of the kit's {@link LedgerExporter} over {@code llm_usage_event} (spec 056).
 *
 * <p>The bean exists only with {@code interviewme.features.ai-ledger-export.enabled=true}, so flag OFF means the job
 * is not even scheduled and nothing is read. With the flag on but a blank URL or key (or a URL the kit refuses) the
 * job is still registered but never reads or sends: it logs the reason once at startup. A failure of the pass is one
 * WARN with the exception class and never reaches a user's AI action (nothing on the request path calls this).
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = AiLedgerExportProperties.PREFIX, name = "enabled", havingValue = "true")
public class AiLedgerExportJob {

    private final LedgerExporter<LlmUsageExportRow> exporter;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Autowired
    public AiLedgerExportJob(AiLedgerExportProperties properties, ExportSource<LlmUsageExportRow> source,
            ExportCursorStore store) {
        this(properties, source, store, Clock.systemUTC());
    }

    AiLedgerExportJob(AiLedgerExportProperties properties, ExportSource<LlmUsageExportRow> source,
            ExportCursorStore store, Clock clock) {
        this.exporter = build(properties, source, store, clock);
    }

    private static LedgerExporter<LlmUsageExportRow> build(AiLedgerExportProperties properties,
            ExportSource<LlmUsageExportRow> source, ExportCursorStore store, Clock clock) {
        if (!properties.configured()) {
            log.warn("ai ledger export flag is on but base-url or api-key is blank: nothing will be read or sent");
            return null;
        }
        try {
            LedgerClient client = new LedgerClient(new LedgerClientConfig(baseUri(properties.baseUrl()),
                    properties.apiKey(), Duration.ofSeconds(properties.timeoutSeconds())));
            ExporterConfig config = ExporterConfig.defaults().withBatchSize(properties.batchSize()).withClock(clock);
            log.info("ai ledger export is on url={} batchSize={}", properties.baseUrl(), properties.batchSize());
            return new LedgerExporter<>(client, source, store, new LlmUsageEventLedgerMapper(), config);
        } catch (IllegalArgumentException e) {
            // The kit's messages never contain the key. Telemetry must not take the application down.
            log.error("ai ledger export disabled: invalid configuration ({})", e.getMessage());
            return null;
        }
    }

    /** The kit resolves the ingest path against the base, which must end with a slash. */
    static URI baseUri(String baseUrl) {
        return URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
    }

    @Scheduled(cron = "${interviewme.features.ai-ledger-export.cron:0 */5 * * * *}", zone = "UTC")
    public void scheduled() {
        execute();
    }

    /**
     * One pass; idempotent (the cursor is the state).
     *
     * @return what the pass did, or empty when it did not run (not configured, still running, or the source or the
     *         cursor store failed)
     */
    public Optional<ExportRunResult> execute() {
        if (exporter == null || !running.compareAndSet(false, true)) {
            return Optional.empty();
        }
        try {
            ExportRunResult result = exporter.runOnce();
            if (result.sent() > 0 || result.skippedRows() > 0 || result.skippedBatches() > 0 || result.failed()) {
                log.info("ai ledger export sent={} duplicates={} rejected={} skippedRows={} skippedBatches={} stoppedBy={}",
                        result.sent(), result.duplicates(), result.rejected(), result.skippedRows(),
                        result.skippedBatches(), result.stoppedBy());
            }
            return Optional.of(result);
        } catch (RuntimeException e) {
            log.warn("ai ledger export failed, cursor kept: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            running.set(false);
        }
    }
}
