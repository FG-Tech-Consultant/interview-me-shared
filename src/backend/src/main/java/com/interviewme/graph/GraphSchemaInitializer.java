package com.interviewme.graph;

import com.ladybugdb.Connection;
import com.ladybugdb.QueryResult;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile("!test")
@RequiredArgsConstructor
public class GraphSchemaInitializer {

    private final Connection graphConnection;

    @PostConstruct
    public void initSchema() {
        log.info("Initializing LadybugDB graph schema...");
        try {
            execute("""
                    CREATE NODE TABLE IF NOT EXISTS Skill(
                        id STRING PRIMARY KEY,
                        name STRING,
                        category STRING,
                        description STRING,
                        isActive BOOLEAN,
                        updatedAt STRING
                    )
                    """);

            execute("""
                    CREATE NODE TABLE IF NOT EXISTS Domain(
                        id STRING PRIMARY KEY,
                        name STRING
                    )
                    """);

            execute("""
                    CREATE NODE TABLE IF NOT EXISTS Tag(
                        name STRING PRIMARY KEY
                    )
                    """);

            execute("""
                    CREATE NODE TABLE IF NOT EXISTS Tenant(
                        id STRING PRIMARY KEY
                    )
                    """);

            execute("""
                    CREATE REL TABLE IF NOT EXISTS BELONGS_TO(
                        FROM Skill TO Domain
                    )
                    """);

            execute("""
                    CREATE REL TABLE IF NOT EXISTS SIMILAR_TO(
                        FROM Skill TO Skill,
                        weight DOUBLE
                    )
                    """);

            log.info("LadybugDB graph schema initialized successfully.");
        } catch (Exception e) {
            log.warn("LadybugDB schema initialization failed: {}", e.getMessage());
        }
    }

    /** DDL results are native handles too — release them (see GraphRagService). */
    private void execute(String cypher) {
        try (QueryResult ignored = graphConnection.query(cypher)) {
            // nothing to read
        }
    }
}
