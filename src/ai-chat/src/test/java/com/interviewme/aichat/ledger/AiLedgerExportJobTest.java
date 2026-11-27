package com.interviewme.aichat.ledger;

import com.sun.net.httpserver.HttpServer;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursor;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursorStore;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportRunResult;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportSource;
import io.github.fhgomes.fhgkit.llm.ledger.export.StopReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 056 — the job against the real kit {@code LedgerClient} and a loopback ledger: cursor idempotency on re-run,
 * stable ids, failure keeps the cursor. In-memory source and store, synthetic rows only.
 */
class AiLedgerExportJobTest {

    private static final Instant T0 = Instant.parse("2026-11-02T10:00:00Z");
    private static final Clock NOW = Clock.fixed(T0.plusSeconds(3600), ZoneOffset.UTC);

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(202);
    private String baseUrl;

    private final List<LlmUsageExportRow> table = new ArrayList<>();
    private final InMemoryStore store = new InMemoryStore();

    @BeforeEach
    void startLedger() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ai-ledger/api/integration/v1/usage-events", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"accepted\":1,\"duplicates\":0,\"rejected\":[]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status.get(), status.get() == 202 ? out.length : -1);
            if (status.get() == 202) {
                ex.getResponseBody().write(out);
            }
            ex.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/ai-ledger/";
    }

    @AfterEach
    void stopLedger() {
        server.stop(0);
    }

    private static LlmUsageExportRow row(long id, Instant createdAt) {
        return new LlmUsageExportRow(id, createdAt, 7L, 42L, "PLATFORM_PROXY", "openai", "claude-sonnet-5",
                "CHAT", 100, 20, 900, "PROFILE", 1, true,
                new BigDecimal("0.0003"), new BigDecimal("0.0003"), new BigDecimal("0.0006"), "claude-sonnet-5");
    }

    private AiLedgerExportJob job(int batchSize) {
        AiLedgerExportProperties props = new AiLedgerExportProperties(true, baseUrl, "ail_test_secret", batchSize, 5);
        return new AiLedgerExportJob(props, new InMemorySource(table), store, NOW);
    }

    private int eventsSent() {
        return bodies.stream().mapToInt(b -> b.split("\"purpose\"", -1).length - 1).sum();
    }

    @Test
    void firstRunSendsEverythingSecondRunSendsNothing() {
        for (int i = 1; i <= 5; i++) {
            table.add(row(i, T0.plusSeconds(i)));
        }
        AiLedgerExportJob job = job(2);

        ExportRunResult first = job.execute().orElseThrow();
        assertThat(first.sent()).isEqualTo(5);
        assertThat(first.stoppedBy()).isEqualTo(StopReason.DRAINED);
        assertThat(bodies).hasSize(3); // 2 + 2 + 1
        assertThat(store.load()).isEqualTo(new ExportCursor(T0.plusSeconds(5), "5"));

        int requestsAfterFirst = bodies.size();
        ExportRunResult second = job.execute().orElseThrow();
        assertThat(second.sent()).isZero();
        assertThat(bodies).hasSize(requestsAfterFirst);
    }

    @Test
    void aRowAddedLaterIsTheOnlyOneSentOnTheNextRun() {
        table.add(row(1, T0.plusSeconds(1)));
        table.add(row(2, T0.plusSeconds(2)));
        AiLedgerExportJob job = job(200);
        job.execute();
        bodies.clear();

        table.add(row(3, T0.plusSeconds(3)));
        ExportRunResult next = job.execute().orElseThrow();

        assertThat(next.sent()).isEqualTo(1);
        assertThat(bodies).hasSize(1);
        assertThat(bodies.get(0)).contains("\"tenantId\":\"7\"").contains("\"userId\":\"42\"");
    }

    @Test
    void eventIdsAreStableAcrossAFreshJobAndCursor() {
        table.add(row(1, T0.plusSeconds(1)));
        job(200).execute();
        String firstBody = bodies.get(0);

        store.save(ExportCursor.START); // lost cursor: everything is resent, with the very same ids
        bodies.clear();
        job(200).execute();

        String id = java.util.UUID.nameUUIDFromBytes("interviewme:llm_usage_event:1".getBytes(StandardCharsets.UTF_8))
                .toString();
        assertThat(firstBody).contains("\"id\":\"" + id + "\"");
        assertThat(bodies.get(0)).contains("\"id\":\"" + id + "\"");
    }

    @Test
    void theWireBodyHasNoContentNoPromptHashNoSessionId() {
        table.add(row(1, T0.plusSeconds(1)));
        job(200).execute();

        String body = bodies.get(0);
        assertThat(body).doesNotContain("promptHash").doesNotContain("prompt_hash").doesNotContain("chat_session")
                .doesNotContain("correlationId\":\"");
        assertThat(body).contains("\"purpose\":\"CHAT\"").contains("\"outcome\":\"OK\"")
                .contains("\"sessionKind\":\"PROFILE\"").contains("\"pricingModel\":\"claude-sonnet-5\"");
    }

    @Test
    void unauthorizedKeepsTheCursorAndTheNextRunResends() {
        table.add(row(1, T0.plusSeconds(1)));
        status.set(401);
        AiLedgerExportJob job = job(200);

        ExportRunResult denied = job.execute().orElseThrow();
        assertThat(denied.stoppedBy()).isEqualTo(StopReason.AUTH);
        assertThat(store.load()).isEqualTo(ExportCursor.START);

        status.set(202);
        ExportRunResult ok = job.execute().orElseThrow();
        assertThat(ok.sent()).isEqualTo(1);
        assertThat(store.load().id()).isEqualTo("1");
    }

    @Test
    void ledgerDownDoesNotThrowAndKeepsTheCursor() {
        table.add(row(1, T0.plusSeconds(1)));
        server.stop(0);

        ExportRunResult down = job(200).execute().orElseThrow();

        assertThat(down.stoppedBy()).isEqualTo(StopReason.UNAVAILABLE);
        assertThat(store.load()).isEqualTo(ExportCursor.START);
    }

    @Test
    void aFailingSourceNeverEscapesTheJob() {
        ExportSource<LlmUsageExportRow> broken = new ExportSource<>() {
            @Override
            public List<LlmUsageExportRow> after(ExportCursor c, Instant s, int l) {
                throw new IllegalStateException("db down");
            }

            @Override
            public ExportCursor cursorOf(LlmUsageExportRow r) {
                return ExportCursor.START;
            }
        };
        AiLedgerExportProperties props = new AiLedgerExportProperties(true, baseUrl, "ail_test_secret", 200, 5);

        assertThat(new AiLedgerExportJob(props, broken, store, NOW).execute()).isEmpty();
        assertThat(bodies).isEmpty();
    }

    @Test
    void notConfiguredReadsNothingAndSendsNothing() {
        table.add(row(1, T0.plusSeconds(1)));
        AiLedgerExportProperties props = new AiLedgerExportProperties(true, "", "", 200, 5);

        assertThat(new AiLedgerExportJob(props, new InMemorySource(table), store, NOW).execute()).isEmpty();
        assertThat(bodies).isEmpty();
        assertThat(store.load()).isEqualTo(ExportCursor.START);
    }

    // --- in-memory ports -------------------------------------------------------------------------------------

    private static final class InMemoryStore implements ExportCursorStore {
        private ExportCursor cursor = ExportCursor.START;

        @Override
        public ExportCursor load() {
            return cursor;
        }

        @Override
        public void save(ExportCursor c) {
            cursor = c;
        }
    }

    private record InMemorySource(List<LlmUsageExportRow> rows) implements ExportSource<LlmUsageExportRow> {
        @Override
        public List<LlmUsageExportRow> after(ExportCursor cursor, Instant settledBefore, int limit) {
            long cursorId = cursor.id().isEmpty() ? Long.MIN_VALUE : Long.parseLong(cursor.id());
            return rows.stream()
                    .filter(r -> r.createdAt().isBefore(settledBefore))
                    .filter(r -> r.createdAt().isAfter(cursor.createdAt())
                            || (r.createdAt().equals(cursor.createdAt()) && r.id() > cursorId))
                    .sorted(Comparator.comparing(LlmUsageExportRow::createdAt).thenComparingLong(LlmUsageExportRow::id))
                    .limit(limit).toList();
        }

        @Override
        public ExportCursor cursorOf(LlmUsageExportRow row) {
            return new ExportCursor(row.createdAt(), Long.toString(row.id()));
        }
    }
}
