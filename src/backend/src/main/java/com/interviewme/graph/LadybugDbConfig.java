package com.interviewme.graph;

import com.ladybugdb.Database;
import com.ladybugdb.Connection;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@Slf4j
public class LadybugDbConfig {

    @Value("${ladybugdb.path:./data/graph.lbug}")
    private String dbPath;

    /**
     * Native buffer pool cap. LadybugDB's default is ~80% of the HOST's physical RAM
     * (it reads sysconf, not the cgroup limit), so inside a 4 GB container it happily
     * grows past the limit and the kernel OOM-kills the JVM — none of it shows up in
     * heap metrics or NMT. The graph is ~2.5 MB on disk; 256 MB is generous.
     */
    @Value("${ladybugdb.buffer-pool-mb:256}")
    private long bufferPoolMb;

    private Database database;
    private Connection connection;

    @Bean
    public Database ladybugDatabase() {
        log.info("Initializing LadybugDB at: {} (bufferPool={}MB)", dbPath, bufferPoolMb);
        java.io.File dir = new java.io.File(dbPath).getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        // Same defaults as Database(String) except the buffer pool size:
        // (path, bufferPoolSize, enableCompression, readOnly, maxDBSize, autoCheckpoint,
        //  checkpointThreshold, throwOnWalReplayFailure, enableChecksums)
        database = new Database(dbPath, bufferPoolMb * 1024 * 1024, true, false, 0L, true, -1L, true, true);
        return database;
    }

    @Bean
    public Connection ladybugConnection(Database db) {
        connection = new Connection(db);
        return connection;
    }

    @PreDestroy
    public void cleanup() {
        log.info("Shutting down LadybugDB...");
        if (connection != null) {
            try { connection.close(); } catch (Exception e) { /* ignore */ }
        }
        if (database != null) {
            try { database.close(); } catch (Exception e) { /* ignore */ }
        }
    }
}
