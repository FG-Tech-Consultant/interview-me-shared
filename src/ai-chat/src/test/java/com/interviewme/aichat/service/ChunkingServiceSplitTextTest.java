package com.interviewme.aichat.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression guard for the {@link ChunkingService#splitText} infinite-loop
 * OOM (incident 2026-06-25). Any content longer than {@code chunkSize} used to
 * trap the loop at a fixed point (start = length - overlap never reaches
 * length), growing the chunk list without bound until the JVM threw
 * OutOfMemoryError mid-profile-save. The {@code @Timeout} fails fast instead of
 * hanging the build if the bug ever returns.
 */
class ChunkingServiceSplitTextTest {

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void splitText_longContent_terminatesWithBoundedChunks() {
        // ~2700 chars with repeated blank lines + periods, mirroring the real
        // profile summary that triggered the OOM.
        String body = ("Software Engineer, mentor and leader with 16+ years of experience. "
                + "I help financial institutions design secure, scalable solutions.\n\n\n\n").repeat(20);

        List<String> chunks = ChunkingService.splitText(body, 2000, 100);

        assertThat(chunks).isNotEmpty();
        // Bounded: for length L, step >= chunkSize - overlap, so far fewer than L chunks.
        assertThat(chunks.size()).isLessThan(body.length() / (2000 - 100) + 5);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void splitText_childSizedWindow_terminates() {
        String parent = "All work and no play makes Jack a dull boy. ".repeat(40); // ~1760 chars
        List<String> chunks = ChunkingService.splitText(parent, 500, 50);
        assertThat(chunks).isNotEmpty();
        assertThat(chunks.size()).isLessThan(parent.length() / (500 - 50) + 5);
    }

    @Test
    void splitText_shortContent_singleChunk() {
        List<String> chunks = ChunkingService.splitText("short text", 2000, 100);
        assertThat(chunks).containsExactly("short text");
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void splitText_lastChunkReachesEndOfText() {
        String text = "x".repeat(2500);
        List<String> chunks = ChunkingService.splitText(text, 1000, 100);
        // Concatenated coverage must include the final character of the input.
        String last = chunks.get(chunks.size() - 1);
        assertThat(text).endsWith(last);
        assertThat(last).isNotEmpty();
    }
}
