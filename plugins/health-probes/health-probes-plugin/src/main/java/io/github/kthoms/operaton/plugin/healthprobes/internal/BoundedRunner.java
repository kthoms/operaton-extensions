/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import io.github.kthoms.operaton.plugin.healthprobes.CheckResult;
import io.github.kthoms.operaton.plugin.healthprobes.HealthStatus;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs one {@link Check} on a worker thread and waits for it at most {@code timeoutMillis}, so a probe
 * never hangs on a stalled database or a blocked engine.
 *
 * <ul>
 *   <li>At most one evaluation of a check is in flight: callers that arrive while it runs share it, and a
 *       stalled evaluation holds its one thread until the underlying call returns but never causes another
 *       thread to be started.
 *   <li>The time bound counts from the start of the evaluation, not from the arrival of the caller: callers
 *       that arrive late get the answer of the same deadline, and once it has passed they get DOWN
 *       ("timed out") at once.
 *   <li>A completed result is served again for {@code cacheTtlMillis} (0 = never), so frequent probes do not
 *       query the database each time. A time-out is never cached.
 * </ul>
 *
 * Thread-safe.
 */
public final class BoundedRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BoundedRunner.class);

    private final Check check;
    private final long timeoutNanos;
    private final long timeoutMillis;
    private final long cacheTtlNanos;
    private final ExecutorService executor;
    private final LongSupplier nanoClock;
    private final Object lock = new Object();
    private CompletableFuture<CheckResult> inFlight;
    private long inFlightStartNanos;
    private CheckResult lastResult;
    private long lastResultNanos;

    public BoundedRunner(
            Check check, long timeoutMillis, long cacheTtlMillis, ExecutorService executor, LongSupplier nanoClock) {
        this.check = check;
        this.timeoutMillis = timeoutMillis;
        this.timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        this.cacheTtlNanos = TimeUnit.MILLISECONDS.toNanos(cacheTtlMillis);
        this.executor = executor;
        this.nanoClock = nanoClock;
    }

    public BoundedRunner(Check check, long timeoutMillis, long cacheTtlMillis, ExecutorService executor) {
        this(check, timeoutMillis, cacheTtlMillis, executor, System::nanoTime);
    }

    /** The check's name. */
    public String name() {
        return check.name();
    }

    /** Starts (or joins, or serves from the cache) an evaluation without waiting for it. */
    public Pending start() {
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            if (cacheTtlNanos > 0 && lastResult != null && now - lastResultNanos < cacheTtlNanos) {
                return new Pending(CompletableFuture.completedFuture(lastResult), now);
            }
            if (inFlight == null || inFlight.isDone()) {
                CompletableFuture<CheckResult> evaluation = new CompletableFuture<>();
                try {
                    executor.execute(() -> evaluate(evaluation));
                } catch (RejectedExecutionException e) {
                    return new Pending(
                            CompletableFuture.completedFuture(new CheckResult(
                                    check.name(),
                                    HealthStatus.DOWN,
                                    "the health probes are closed (the process engine was shut down)",
                                    Duration.ZERO)),
                            now);
                }
                inFlight = evaluation;
                inFlightStartNanos = now;
            }
            return new Pending(inFlight, inFlightStartNanos + timeoutNanos);
        }
    }

    /** Runs the check and waits for it at most the time bound. */
    public CheckResult run() {
        return start().await();
    }

    /** An evaluation that was started and can be waited for. */
    public final class Pending {

        private final CompletableFuture<CheckResult> evaluation;
        private final long deadlineNanos;

        private Pending(CompletableFuture<CheckResult> evaluation, long deadlineNanos) {
            this.evaluation = evaluation;
            this.deadlineNanos = deadlineNanos;
        }

        /** Waits until the evaluation finished or its deadline (start of the evaluation plus the time-out) passed. */
        public CheckResult await() {
            long remainingNanos = deadlineNanos - nanoClock.getAsLong();
            try {
                return evaluation.get(Math.max(remainingNanos, 0), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                LOG.warn("Health check '{}' did not finish within {} ms", check.name(), timeoutMillis);
                return new CheckResult(
                        check.name(),
                        HealthStatus.DOWN,
                        "timed out after " + timeoutMillis + " ms",
                        Duration.ofMillis(timeoutMillis));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new CheckResult(
                        check.name(), HealthStatus.DOWN, "interrupted while waiting for the check", Duration.ZERO);
            } catch (ExecutionException e) {
                throw new IllegalStateException("Health check '" + check.name() + "' failed unexpectedly", e);
            }
        }
    }

    private void evaluate(CompletableFuture<CheckResult> evaluation) {
        long start = System.nanoTime();
        try {
            Check.Outcome outcome = check.evaluate();
            finish(
                    evaluation,
                    new CheckResult(
                            check.name(),
                            outcome.status(),
                            outcome.detail(),
                            Duration.ofNanos(System.nanoTime() - start)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finish(
                    evaluation,
                    new CheckResult(
                            check.name(),
                            HealthStatus.DOWN,
                            "interrupted (the health probes were closed)",
                            Duration.ofNanos(System.nanoTime() - start)));
        } catch (Exception e) {
            finish(evaluation, failed(e, start));
        } catch (Error e) {
            finish(evaluation, failed(e, start));
            throw e;
        }
    }

    private void finish(CompletableFuture<CheckResult> evaluation, CheckResult result) {
        synchronized (lock) {
            lastResult = result;
            lastResultNanos = nanoClock.getAsLong();
        }
        evaluation.complete(result);
    }

    private CheckResult failed(Throwable failure, long start) {
        LOG.warn("Health check '{}' failed", check.name(), failure);
        return new CheckResult(
                check.name(),
                HealthStatus.DOWN,
                "check failed: " + failure.getClass().getSimpleName() + " (see the log for the cause)",
                Duration.ofNanos(System.nanoTime() - start));
    }
}
