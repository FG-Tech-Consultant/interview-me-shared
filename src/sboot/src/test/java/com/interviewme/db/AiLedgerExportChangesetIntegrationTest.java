package com.interviewme.db;

import com.interviewme.aichat.ledger.AiLedgerExportJob;
import com.interviewme.aichat.ledger.AiLedgerExportProperties;
import com.interviewme.aichat.ledger.JdbcAiLedgerCursorStore;
import com.interviewme.aichat.ledger.JdbcLlmUsageExportSource;
import com.interviewme.aichat.ledger.LlmUsageExportRow;
import com.sun.net.httpserver.HttpServer;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportCursor;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportRunResult;
import io.github.fhgomes.fhgkit.llm.ledger.export.StopReason;
import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.CompositeResourceAccessor;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 056 against a real Postgres (pgvector image, as {@code :backend}'s integration tests): the three real changelogs
 * that define {@code llm_usage_event} run first (plus stand-ins for the tables they reference), the table is filled,
 * and only then our two changesets run.
 *
 * <p>The whole master is not used on purpose: on an empty database it does not complete today
 * ({@code oauth2_audit_log} is created by two changelogs without a precondition), a defect that predates this spec and
 * is unrelated to it; it also loads gitignored geo CSVs. Registration in the master is asserted separately, by text. Covers the
 * populated-table claim, MARK_RAN on a second run, the keyset source and cursor store, the whole job twice (second run
 * sends nothing) and the rollback. Synthetic rows only: no chat or visitor text exists anywhere in this test.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AiLedgerExportChangesetIntegrationTest {

    private static final String MASTER = "db/changelog/db.changelog-master.yaml";
    private static final String OURS_1 = "db/changelog/20261109190905-create-ai-ledger-cursor.xml";
    private static final String OURS_2 = "db/changelog/20261109190915-add-index-llm-usage-event-created-id.xml";
    private static final int OUR_CHANGESETS = 2;
    private static final int ROWS = 1000;
    private static final String FAKE_PROMPT_HASH = "abcdef0123456789";

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("pgvector/pgvector:pg18")
            .withDatabaseName("interviewme_changeset").withUsername("test").withPassword("test")
            .withInitScript("init-pgvector.sql");

    private static Connection connection;
    private static Liquibase liquibase;
    private static JdbcTemplate jdbc;
    private static DriverManagerDataSource dataSource;

    @BeforeAll
    static void migrateTheLedgerTableThenOnlyOurs() throws Exception {
        POSTGRES.start();
        connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);

        // Stand-ins for what the real changelogs reference (not what this test is about).
        jdbc.execute("CREATE TABLE tenant (id BIGSERIAL PRIMARY KEY, name VARCHAR(255) NOT NULL UNIQUE, "
                + "created_at TIMESTAMPTZ NOT NULL)");
        jdbc.execute("CREATE TABLE users (id BIGSERIAL PRIMARY KEY)");
        jdbc.execute("CREATE TABLE rag_audit (id BIGSERIAL PRIMARY KEY, tenant_id BIGINT, created_at TIMESTAMPTZ)");

        Path dir = Files.createTempDirectory("ai-ledger-it");
        Files.writeString(dir.resolve("before-ours.yaml"), "databaseChangeLog:\n"
                + include("db/changelog/20260507060000-create-llm-usage-event.xml")
                + include("db/changelog/20260818120000-alter-llm-usage-event-telemetry.xml")
                + include("db/changelog/20260819033019-add-prompt-hash-columns.xml"));
        Files.writeString(dir.resolve("ours.yaml"), "databaseChangeLog:\n" + include(OURS_1) + include(OURS_2));
        liquibase(dir, "before-ours.yaml").update(new Contexts());
        liquibase = liquibase(dir, "ours.yaml");

        jdbc.update("INSERT INTO tenant (name, created_at) VALUES ('tenant-a', now())");
        Long tenant = jdbc.queryForObject("SELECT id FROM tenant WHERE name = 'tenant-a'", Long.class);
        // 1000 settled rows, three per timestamp (ties), alternating priced/unpriced, a fake prompt hash and a session
        // id that must never reach the ledger; then 5 rows of "now" that the settle window must hold back.
        jdbc.update("INSERT INTO llm_usage_event (tenant_id, user_id, source, provider, model, request_kind, "
                + "input_tokens, output_tokens, total_tokens, latency_ms, created_at, chat_session_id, session_kind, "
                + "turn_index, est_input_cost, est_output_cost, est_total_cost, pricing_model, priced, prompt_hash) "
                + "SELECT ?, NULL, 'PLATFORM_PROXY', 'openai', 'claude-sonnet-5', 'visitor_chat', 100 + g, 20, 120 + g, "
                + "500, timestamptz '2026-11-01 10:00:00+00' + ((g / 3) || ' seconds')::interval, g, 'PROFILE', 1, "
                + "CASE WHEN g % 2 = 0 THEN 0.0003 ELSE 0 END, CASE WHEN g % 2 = 0 THEN 0.0003 ELSE 0 END, "
                + "CASE WHEN g % 2 = 0 THEN 0.0006 ELSE 0 END, 'claude-sonnet-5', g % 2 = 0, ? "
                + "FROM generate_series(1, ?) g", tenant, FAKE_PROMPT_HASH, ROWS);
        jdbc.update("INSERT INTO llm_usage_event (tenant_id, source, provider, model, request_kind, input_tokens, "
                + "output_tokens, total_tokens, created_at) SELECT ?, 'PLATFORM_PROXY', 'openai', 'm', 'chat', 1, 1, 2, now() "
                + "FROM generate_series(1, 5)", tenant);
    }

    private static String include(String file) {
        return "  - include:\n      file: " + file + "\n";
    }

    private static Liquibase liquibase(Path dir, String rootChangeLog) throws Exception {
        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
        return new Liquibase(rootChangeLog,
                new CompositeResourceAccessor(new DirectoryResourceAccessor(dir), new ClassLoaderResourceAccessor()), database);
    }

    @AfterAll
    static void stop() throws Exception {
        if (connection != null) {
            connection.close();
        }
        POSTGRES.stop();
    }

    private static boolean indexExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_indexes WHERE indexname = 'idx_llm_usage_event_created_id')", Boolean.class));
    }

    private static boolean cursorTableExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('public.ai_ledger_cursor') IS NOT NULL", Boolean.class));
    }

    @Test
    @Order(0)
    void bothChangesetsAreRegisteredInOrderAndOnlyNewerOnesFollow() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(MASTER)) {
            String master = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int first = master.indexOf(OURS_1);
            int second = master.indexOf(OURS_2);
            assertThat(first).isPositive();
            assertThat(second).isGreaterThan(first);
            // Later specs may append their own changesets (e.g. spec 060 jev_replay); anything after
            // ours must carry a newer timestamp, so ours never runs after a changeset written later.
            String ours2Stamp = OURS_2.substring(OURS_2.lastIndexOf('/') + 1, OURS_2.lastIndexOf('/') + 15);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("file: db/changelog/(\\d{14})-")
                    .matcher(master.substring(second + OURS_2.length()));
            while (m.find()) {
                assertThat(m.group(1)).isGreaterThan(ours2Stamp);
            }
        }
    }

    @Test
    @Order(1)
    void changesetsApplyOnAPopulatedTableWithoutTouchingIt() throws Exception {
        assertThat(indexExists()).isFalse();
        assertThat(cursorTableExists()).isFalse();

        liquibase.update(OUR_CHANGESETS, "");

        assertThat(indexExists()).isTrue();
        assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_llm_usage_event_created_id'",
                String.class)).contains("(created_at, id)");
        assertThat(cursorTableExists()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llm_usage_event", Integer.class)).isEqualTo(ROWS + 5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_ledger_cursor", Integer.class)).isZero();
    }

    @Test
    @Order(2)
    void aSecondRunIsMarkRanNotAnError() throws Exception {
        jdbc.update("DELETE FROM databasechangelog WHERE id IN ('20261109190905-1', '20261109190915-1')");

        liquibase.update(new Contexts());

        List<String> exectypes = jdbc.queryForList(
                "SELECT exectype FROM databasechangelog WHERE id IN ('20261109190905-1', '20261109190915-1')", String.class);
        assertThat(exectypes).containsExactly("MARK_RAN", "MARK_RAN");
        assertThat(indexExists()).isTrue();
        assertThat(cursorTableExists()).isTrue();
    }

    @Test
    @Order(3)
    void sourceAndStorePageThroughEveryRowOnceInOrderAndHoldBackUnsettledOnes() {
        JdbcLlmUsageExportSource source = new JdbcLlmUsageExportSource(jdbc);
        JdbcAiLedgerCursorStore store = new JdbcAiLedgerCursorStore(jdbc);
        Instant settledBefore = Instant.now().minusSeconds(60);

        assertThat(store.load()).isEqualTo(ExportCursor.START);

        List<Long> seen = new ArrayList<>();
        ExportCursor cursor = store.load();
        while (true) {
            List<LlmUsageExportRow> page = source.after(cursor, settledBefore, 128);
            if (page.isEmpty()) {
                break;
            }
            page.forEach(r -> seen.add(r.id()));
            cursor = source.cursorOf(page.get(page.size() - 1));
            store.save(cursor);
            assertThat(store.load()).isEqualTo(cursor);
        }

        assertThat(seen).hasSize(ROWS).doesNotHaveDuplicates().isSorted();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_ledger_cursor", Integer.class)).isEqualTo(1);

        LlmUsageExportRow first = source.after(ExportCursor.START, settledBefore, 1).get(0);
        assertThat(first.tenantId()).isPositive();
        assertThat(first.userId()).isNull();
        assertThat(first.requestKind()).isEqualTo("visitor_chat");
        assertThat(first.sessionKind()).isEqualTo("PROFILE");
        jdbc.update("DELETE FROM ai_ledger_cursor");
    }

    @Test
    @Order(4)
    void theWholeJobRunsTwiceAndTheSecondRunSendsNothing() throws Exception {
        List<String> bodies = new CopyOnWriteArrayList<>();
        HttpServer ledger = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        ledger.createContext("/ai-ledger/api/integration/v1/usage-events", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"accepted\":1,\"duplicates\":0,\"rejected\":[]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(202, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        ledger.start();
        try {
            String baseUrl = "http://127.0.0.1:" + ledger.getAddress().getPort() + "/ai-ledger/";
            AiLedgerExportJob job = new AiLedgerExportJob(
                    new AiLedgerExportProperties(true, baseUrl, "ail_test_secret", 300, 5),
                    new JdbcLlmUsageExportSource(jdbc), new JdbcAiLedgerCursorStore(jdbc));

            ExportRunResult first = job.execute().orElseThrow();
            assertThat(first.sent()).isEqualTo(ROWS);
            assertThat(first.stoppedBy()).isEqualTo(StopReason.DRAINED);
            assertThat(bodies).hasSize(4); // 300 + 300 + 300 + 100

            Set<String> ids = new HashSet<>();
            Matcher m = Pattern.compile("\"id\":\"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\"")
                    .matcher(String.join("", bodies));
            while (m.find()) {
                ids.add(m.group(1));
            }
            assertThat(ids).hasSize(ROWS);
            String all = String.join("", bodies);
            assertThat(all).doesNotContain(FAKE_PROMPT_HASH).doesNotContain("promptHash").doesNotContain("chat_session");
            assertThat(all).contains("\"purpose\":\"VISITOR_CHAT\"").contains("\"cost\":{\"status\":\"ESTIMATED\"");

            ExportRunResult second = job.execute().orElseThrow();
            assertThat(second.sent()).isZero();
            assertThat(bodies).hasSize(4);
        } finally {
            ledger.stop(0);
        }
    }

    @Test
    @Order(5)
    void rollbackDropsBothObjectsAndLeavesTheRowsAlone() throws Exception {
        liquibase.rollback(OUR_CHANGESETS, "");

        assertThat(indexExists()).isFalse();
        assertThat(cursorTableExists()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM llm_usage_event", Integer.class)).isEqualTo(ROWS + 5);
    }
}
