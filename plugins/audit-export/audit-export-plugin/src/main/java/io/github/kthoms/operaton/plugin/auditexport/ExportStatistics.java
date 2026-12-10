/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/** Counters of the exporter since the engine started; thread-safe. */
public final class ExportStatistics {

    private final AtomicLong exportedEvents = new AtomicLong();
    private final AtomicLong exportedBatches = new AtomicLong();
    private final AtomicLong failedCycles = new AtomicLong();
    private final AtomicLong consecutiveFailures = new AtomicLong();
    private final AtomicLong lateRows = new AtomicLong();
    private final AtomicLong gapRows = new AtomicLong();
    private final AtomicLong missedRows = new AtomicLong();
    private volatile String lastError;
    private volatile Instant lastErrorAt;
    private volatile Instant lastSuccess;
    private volatile Instant lastCycleSuccess;
    private volatile String lastGap;
    private volatile long backlogAgeMillis;
    private volatile boolean backlogAlarm;
    private volatile String cursor;

    /** Events the sink accepted (a repeated batch counts again; gap events included). */
    public long getExportedEvents() {
        return exportedEvents.get();
    }

    /** Batches the sink accepted. */
    public long getExportedBatches() {
        return exportedBatches.get();
    }

    /** Export cycles that ended in an error. */
    public long getFailedCycles() {
        return failedCycles.get();
    }

    /** Failed cycles since the last successful one; non-zero means the export is currently stuck. */
    public long getConsecutiveFailures() {
        return consecutiveFailures.get();
    }

    /** Message of the last failure, or {@code null} when none happened (kept after a recovery; see {@link #getLastErrorAt}). */
    public String getLastError() {
        return lastError;
    }

    /** When the last failure happened, or {@code null}. */
    public Instant getLastErrorAt() {
        return lastErrorAt;
    }

    /** When a batch was last accepted, or {@code null}. */
    public Instant getLastSuccess() {
        return lastSuccess;
    }

    /** When a cycle last ended without an error (with or without anything to send), or {@code null}. */
    public Instant getLastCycleSuccess() {
        return lastCycleSuccess;
    }

    /** Rows exported after the watermark had passed their timestamp, within the overlap (expected for long transactions). */
    public long getLateRows() {
        return lateRows.get();
    }

    /**
     * Rows found more than the overlap behind the watermark, each reported with a gap event and an ERROR: the ones up to
     * twice the overlap behind were exported, the ones further behind were not (also counted in {@link #getMissedRows}).
     * Either shows that the overlap is too small. Alert on any value above zero.
     */
    public long getGapRows() {
        return gapRows.get();
    }

    /**
     * Rows found in the audit horizon, behind the re-check window of twice the overlap: they committed too late, were
     * <b>not</b> exported, and were reported with a gap event naming their time range. Included in {@link #getGapRows}.
     */
    public long getMissedRows() {
        return missedRows.get();
    }

    /** Description of the last gap, or {@code null}. */
    public String getLastGap() {
        return lastGap;
    }

    /** Age of the oldest row waiting for export, measured after a failed cycle; 0 after a successful one. */
    public long getBacklogAgeMillis() {
        return backlogAgeMillis;
    }

    /** True while the backlog is older than the backlog alarm (rows may soon be removed by the history cleanup). */
    public boolean isBacklogAlarm() {
        return backlogAlarm;
    }

    /** The persisted export state as last read or written by this exporter, or {@code null}. */
    public String getCursor() {
        return cursor;
    }

    void batchExported(int events, String newCursor) {
        exportedEvents.addAndGet(events);
        exportedBatches.incrementAndGet();
        lastSuccess = Instant.now();
        cursor = newCursor;
    }

    void lateRowsExported(int late, int gaps, int events) {
        lateRows.addAndGet(late);
        gapRows.addAndGet(gaps);
        exportedEvents.addAndGet(events);
        exportedBatches.incrementAndGet();
        lastSuccess = Instant.now();
    }

    void missedRowsReported(long missed, int events) {
        missedRows.addAndGet(missed);
        gapRows.addAndGet(missed);
        exportedEvents.addAndGet(events);
        exportedBatches.incrementAndGet();
        lastSuccess = Instant.now();
    }

    void gapDetected(String message) {
        lastGap = message;
    }

    void cursorKnown(String value) {
        cursor = value;
    }

    void cycleSucceeded() {
        consecutiveFailures.set(0);
        lastCycleSuccess = Instant.now();
        backlogAgeMillis = 0;
        backlogAlarm = false;
    }

    void cycleFailed(String message) {
        failedCycles.incrementAndGet();
        consecutiveFailures.incrementAndGet();
        lastError = message;
        lastErrorAt = Instant.now();
    }

    void backlog(long ageMillis, boolean alarm) {
        backlogAgeMillis = ageMillis;
        backlogAlarm = alarm;
    }
}
