package com.interviewme.service.reindex;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory status record for one admin reindex run. Lives only in the
 * {@link ReindexService} registry (not persisted) — restarting the app drops
 * the history, which is fine for an operational maintenance tool.
 */
public class ReindexJob {

    public enum Scope { ALL, PROFILE, JOB_POSTING }

    public enum Status { RUNNING, COMPLETED, FAILED }

    private final String id;
    private final Scope scope;
    private final Long targetId;        // null for ALL scope
    private final Long requestedByUserId;
    private final Instant startedAt;

    private volatile Status status = Status.RUNNING;
    private volatile Instant finishedAt;
    private volatile String error;

    private final AtomicInteger profiles = new AtomicInteger();
    private final AtomicInteger skills = new AtomicInteger();
    private final AtomicInteger jobs = new AtomicInteger();
    private final AtomicInteger education = new AtomicInteger();
    private final AtomicInteger projects = new AtomicInteger();
    private final AtomicInteger stories = new AtomicInteger();
    private final AtomicInteger jobPostings = new AtomicInteger();
    private final AtomicInteger errors = new AtomicInteger();

    public ReindexJob(String id, Scope scope, Long targetId, Long requestedByUserId, Instant startedAt) {
        this.id = id;
        this.scope = scope;
        this.targetId = targetId;
        this.requestedByUserId = requestedByUserId;
        this.startedAt = startedAt;
    }

    void completed(Instant when) { this.status = Status.COMPLETED; this.finishedAt = when; }

    void failed(Instant when, String message) {
        this.status = Status.FAILED;
        this.finishedAt = when;
        this.error = message;
    }

    public String getId() { return id; }
    public Scope getScope() { return scope; }
    public Long getTargetId() { return targetId; }
    public Long getRequestedByUserId() { return requestedByUserId; }
    public Status getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public String getError() { return error; }

    public AtomicInteger profiles() { return profiles; }
    public AtomicInteger skills() { return skills; }
    public AtomicInteger jobs() { return jobs; }
    public AtomicInteger education() { return education; }
    public AtomicInteger projects() { return projects; }
    public AtomicInteger stories() { return stories; }
    public AtomicInteger jobPostings() { return jobPostings; }
    public AtomicInteger errors() { return errors; }

    /** Flat JSON-friendly view for the admin status endpoint. */
    public Map<String, Object> toView() {
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("profiles", profiles.get());
        counts.put("skills", skills.get());
        counts.put("jobs", jobs.get());
        counts.put("education", education.get());
        counts.put("projects", projects.get());
        counts.put("stories", stories.get());
        counts.put("jobPostings", jobPostings.get());
        counts.put("errors", errors.get());

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", id);
        view.put("scope", scope.name());
        view.put("targetId", targetId);
        view.put("requestedByUserId", requestedByUserId);
        view.put("status", status.name());
        view.put("startedAt", startedAt == null ? null : startedAt.toString());
        view.put("finishedAt", finishedAt == null ? null : finishedAt.toString());
        view.put("error", error);
        view.put("counts", counts);
        return view;
    }
}
