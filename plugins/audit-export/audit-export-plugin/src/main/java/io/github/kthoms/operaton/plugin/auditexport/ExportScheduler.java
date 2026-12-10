/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.time.Duration;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs export cycles on one daemon thread: after a successful cycle the next one starts after the poll interval; after
 * the n-th failure in a row the delay is {@code poll interval x 2^n}, at most the maximum back-off, and falls back on the
 * first success. A failure is logged at ERROR and counted, never fatal: the next cycle repeats the batch from the cursor.
 *
 * <p>Every {@link Throwable} is caught at the cycle boundary, {@link Error}s included (a {@code NoSuchMethodError} after
 * an engine upgrade, a {@code StackOverflowError}, an {@code OutOfMemoryError}): the executor would store it in a future
 * nobody reads, so without the catch the export would stop or fail without a trace. It is logged with its stack trace,
 * counted, and the cycle backs off; it is not rethrown, because rethrowing on this thread would only hide it again in
 * that future. Whether the JVM survives an {@code OutOfMemoryError} is up to the JVM's own settings.
 *
 * <p>After a failure the age of the oldest row still waiting is measured; when it reaches the backlog alarm an ERROR
 * says that the history cleanup may remove rows before they are exported.
 */
final class ExportScheduler implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ExportScheduler.class);

    private final AuditExporter exporter;
    private final ExportStatistics statistics;
    private final long intervalMillis;
    private final long maxBackoffMillis;
    private final long backlogAlarmMillis;
    private final ScheduledThreadPoolExecutor executor;
    private volatile boolean closed;
    private long failures;

    ExportScheduler(
            String engineName,
            AuditExporter exporter,
            ExportStatistics statistics,
            long intervalMillis,
            long maxBackoffMillis,
            long backlogAlarmMillis) {
        this.exporter = exporter;
        this.statistics = statistics;
        this.intervalMillis = intervalMillis;
        this.maxBackoffMillis = maxBackoffMillis;
        this.backlogAlarmMillis = backlogAlarmMillis;
        this.executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "audit-export-" + engineName);
            t.setDaemon(true);
            return t;
        });
        this.executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    void start() {
        schedule(intervalMillis);
    }

    private void schedule(long delayMillis) {
        if (closed) {
            return;
        }
        try {
            executor.schedule(this::cycle, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            if (!closed) {
                throw e;
            }
        }
    }

    private void cycle() {
        long next = intervalMillis;
        try {
            exporter.exportDue();
            failures = 0;
            statistics.cycleSucceeded();
        } catch (AuditExportException e) {
            next = failed(e.getMessage(), e.getCause() == null ? null : e);
        } catch (Throwable e) { // NOSONAR: the cycle boundary; see the class comment
            next = failed(e.getClass().getName() + ": " + e.getMessage(), e);
        } finally {
            schedule(next);
        }
    }

    private long failed(String message, Throwable withStack) {
        if (closed) {
            LOG.debug("audit-export: cycle interrupted by shutdown: {}", message);
            return intervalMillis;
        }
        statistics.cycleFailed(message);
        failures++;
        long delay = Math.min(maxBackoffMillis, intervalMillis << Math.min(failures, 20));
        if (withStack != null) {
            LOG.error(
                    "audit-export: export cycle {} failed, retrying in {} ms: {}", failures, delay, message, withStack);
        } else {
            LOG.error("audit-export: export cycle {} failed, retrying in {} ms: {}", failures, delay, message);
        }
        checkBacklog();
        return delay;
    }

    private void checkBacklog() {
        long age;
        try {
            age = exporter.backlogAgeMillis();
        } catch (Throwable e) { // NOSONAR: same boundary as cycle()
            LOG.error("audit-export: cannot measure the export backlog: {}", e.toString(), e);
            return;
        }
        boolean alarm = age >= backlogAlarmMillis;
        statistics.backlog(age, alarm);
        if (alarm) {
            LOG.error(
                    "audit-export: the oldest operation log row waiting for export is {} old (backlog alarm {}); the"
                            + " history cleanup removes rows after their historyTimeToLive, and a removed row is never"
                            + " exported",
                    Duration.ofMillis(age),
                    Duration.ofMillis(backlogAlarmMillis));
        }
    }

    @Override
    public void close() {
        closed = true;
        exporter.stop();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                LOG.warn("audit-export: an export cycle did not finish within 10 s of shutdown and was interrupted");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
