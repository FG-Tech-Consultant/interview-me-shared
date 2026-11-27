package com.interviewme.graph;

import com.ladybugdb.Connection;
import com.ladybugdb.Database;
import com.ladybugdb.FlatTuple;
import com.ladybugdb.QueryResult;
import com.ladybugdb.Value;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LadybugDbSmokeTest {

    @TempDir
    static Path tempDir;

    private static Database db;
    private static Connection conn;

    @BeforeAll
    static void setup() {
        // Same constructor shape as LadybugDbConfig: a bounded native buffer pool. If the
        // positional arguments ever shift in a lbug upgrade, this is where it breaks first.
        db = new Database(tempDir.resolve("test.lbug").toString(), 64L * 1024 * 1024, true, false, 0L, true, -1L, true, true);
        conn = new Connection(db);

        execute("CREATE NODE TABLE Skill(id INT64 PRIMARY KEY, name STRING, category STRING, isActive BOOLEAN)");
        execute("CREATE REL TABLE SIMILAR_TO(FROM Skill TO Skill, weight DOUBLE)");
        execute("CREATE REL TABLE REQUIRES(FROM Skill TO Skill)");
    }

    @AfterAll
    static void teardown() {
        if (conn != null) conn.close();
        if (db != null) db.close();
    }

    private static void execute(String cypher) {
        try (QueryResult ignored = conn.query(cypher)) { /* native handle released */ }
    }

    @Test
    void shouldCreateSkillNodesAndSimilarToRelationship() {
        execute("CREATE (s1:Skill {id: 1, name: 'Java', category: 'Programming Language', isActive: true})");
        execute("CREATE (s2:Skill {id: 2, name: 'Spring Boot', category: 'Framework', isActive: true})");

        execute("""
                MATCH (s1:Skill {id: 1}), (s2:Skill {id: 2})
                CREATE (s1)-[:SIMILAR_TO {weight: 0.8}]->(s2)
                """);

        try (QueryResult result = conn.query("""
                MATCH (s1:Skill {name: 'Java'})-[:SIMILAR_TO]->(s2:Skill)
                RETURN s2.name AS relatedSkill, s2.category AS category
                """)) {
            assertTrue(result.hasNext(), "Should find related skills");
            try (FlatTuple row = result.getNext(); Value name = row.getValue(0); Value category = row.getValue(1)) {
                assertEquals("Spring Boot", name.getValue().toString());
                assertEquals("Framework", category.getValue().toString());
            }
            assertFalse(result.hasNext(), "Should have exactly one related skill");
        }
    }

    @Test
    void shouldTraverseMultipleHops() {
        execute("""
                CREATE (s1:Skill {id: 10, name: 'Python', category: 'Programming Language', isActive: true})
                CREATE (s2:Skill {id: 11, name: 'Django', category: 'Framework', isActive: true})
                CREATE (s3:Skill {id: 12, name: 'REST APIs', category: 'Concept', isActive: true})
                CREATE (s1)-[:REQUIRES]->(s2)
                CREATE (s2)-[:REQUIRES]->(s3)
                """);

        List<String> skills = new ArrayList<>();
        try (QueryResult result = conn.query("""
                MATCH (start:Skill {name: 'Python'})-[:REQUIRES*1..2]->(related:Skill)
                RETURN related.name AS skill ORDER BY skill
                """)) {
            while (result.hasNext()) {
                try (FlatTuple row = result.getNext(); Value v = row.getValue(0)) {
                    skills.add(v.getValue().toString());
                }
            }
        }
        assertEquals(2, skills.size());
        assertTrue(skills.contains("Django"));
        assertTrue(skills.contains("REST APIs"));
    }

    /**
     * Regression for the 2026-09-25 PROD OOM: thousands of closed query results must not
     * grow the process. With handles closed, RSS after 3000 queries stays within a small
     * margin of the baseline; with the leak it grew by several hundred MB at this count.
     */
    @Test
    void closedQueryResultsMustNotGrowNativeMemory() throws Exception {
        execute("CREATE (s:Skill {id: 99, name: 'Kafka', category: 'Messaging', isActive: true})");
        // warm up so lazily-allocated native structures don't count
        for (int i = 0; i < 200; i++) execute("MATCH (s:Skill) WHERE s.isActive = true RETURN s.name AS name");

        long before = rssKb();
        for (int i = 0; i < 3000; i++) {
            try (QueryResult r = conn.query("MATCH (s:Skill) WHERE s.isActive = true RETURN s.name AS name")) {
                while (r.hasNext()) {
                    try (FlatTuple row = r.getNext(); Value v = row.getValue(0)) { v.getValue(); }
                }
            }
        }
        long after = rssKb();
        assertTrue(after - before < 64 * 1024,
            "RSS grew by " + (after - before) / 1024 + " MB across 3000 closed queries — native handles leaking?");
    }

    private static long rssKb() throws Exception {
        Path status = Path.of("/proc/self/status");
        if (!java.nio.file.Files.exists(status)) return 0; // non-Linux CI: test degrades to a no-op
        for (String line : java.nio.file.Files.readAllLines(status)) {
            if (line.startsWith("VmRSS:")) return Long.parseLong(line.replaceAll("[^0-9]", ""));
        }
        return 0;
    }
}
