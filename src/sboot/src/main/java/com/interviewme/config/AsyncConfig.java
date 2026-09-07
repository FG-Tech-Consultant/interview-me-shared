package com.interviewme.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean
    public Executor taskExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * Bounded pool for best-effort RAG re-indexing (embedding + chunking) so a
     * burst of concurrent profile saves cannot exhaust the DB connection pool.
     * The save's HTTP request returns after the DB write (1 connection); the
     * reindex is drained a few at a time off a large queue. Sized small on
     * purpose — embeddings are not latency-critical and must not starve
     * request-serving connections. (Demo hardening 2026-06-25.)
     */
    @Bean("reindexExecutor")
    public Executor reindexExecutor(
            @Value("${interviewme.reindex.core-pool-size:2}") int corePoolSize,
            @Value("${interviewme.reindex.max-pool-size:4}") int maxPoolSize,
            @Value("${interviewme.reindex.queue-capacity:10000}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("reindex-");
        // If the (large) queue ever fills, run on the caller rather than drop —
        // degrades to synchronous but never loses an index update.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
