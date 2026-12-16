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
 * Runs one {@link Check} on a worker thread and waits for it at most {@code timeoutMillis}, so a probe never hangs on a
 * stalled database or a blocked engine.
 *
 * <ul>
 *   <li>A probe that finds no evaluation running starts its own and waits for it until its time-out.
 *   <li>Probes that overlap in time share the evaluation that is running within its time-out (it started while they were
 *       in flight). Nothing else is shared: no evaluation is ever started for a later caller, and no result is reused
 *       except through the cache time below.
 *   <li>An evaluation still running after its time-out belongs to an earlier, timed-out probe. A new probe does not
 *       wait for it and does not start another one (that would pile up threads on a stalled database): it reports DOWN
 *       "still running" until the stalled call returns. So a probe never reports UP for a check that is stalled.
 *   <li>A completed result is served again for {@code cacheTtlMillis} (0 = never). A time-out is never cached, and neither is the
 *       late answer of an evaluation that exceeded its time-out.
 *   <li>Age of an answer: without the cache an UP answer comes from an evaluation that started at most one time-out before
 *       the probe; with the cache it is at most {@code cacheTtlMillis} plus one time-out old.
 * </ul>
 *
 * Thread-safe.
 */
public final class BoundedRunner {

    private static final Logger LOG = LoggerFactory.getLogger(BoundedRunner.class);

    private final Check check;
    private final long timeoutMillis;
    private final long timeoutNanos;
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

    /** Starts (or joins an overlapping, or serves from the cache) an evaluation without waiting for it. */
    public Pending start() {
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            if (cacheTtlNanos > 0 && lastResult != null && now - lastResultNanos < cacheTtlNanos) {
                return new Pending(CompletableFuture.completedFuture(lastResult), now);
            }
            if (inFlight != null && !inFlight.isDone()) {
                long deadline = inFlightStartNanos + timeoutNanos;
                if (now < deadline) {
                    return new Pending(inFlight, deadline);
                }
                long runningMillis = TimeUnit.NANOSECONDS.toMillis(now - inFlightStartNanos);
                return completed(
                        HealthStatus.DOWN,
                        "still running: the previous evaluation exceeded its time-out of " + timeoutMillis
                                + " ms and has not returned after " + runningMillis + " ms",
                        now);
            }
            CompletableFuture<CheckResult> evaluation = new CompletableFuture<>();
            try {
                executor.execute(() -> evaluate(evaluation, now));
            } catch (RejectedExecutionException e) {
                return completed(
                        HealthStatus.DOWN, "the health probes are closed (the process engine was shut down)", now);
            }
            inFlight = evaluation;
            inFlightStartNanos = now;
            return new Pending(evaluation, now + timeoutNanos);
        }
    }

    private Pending completed(HealthStatus status, String detail, long now) {
        return new Pending(
                CompletableFuture.completedFuture(new CheckResult(check.name(), status, detail, Duration.ZERO)), now);
    }

    /** Runs the check and waits for it at most the time bound. */
    public CheckResult run() {
        return start().await();
    }

    /** An evaluation that was started or joined and can be waited for. */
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

    private void evaluate(CompletableFuture<CheckResult> evaluation, long startedNanos) {
        long start = System.nanoTime();
        try {
            Check.Outcome outcome = check.evaluate();
            finish(
                    evaluation,
                    startedNanos,
                    new CheckResult(
                            check.name(),
                            outcome.status(),
                            outcome.detail(),
                            Duration.ofNanos(System.nanoTime() - start)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finish(
                    evaluation,
                    startedNanos,
                    new CheckResult(
                            check.name(),
                            HealthStatus.DOWN,
                            "interrupted (the health probes were closed)",
                            Duration.ofNanos(System.nanoTime() - start)));
        } catch (Exception e) {
            finish(evaluation, startedNanos, failed(e, start));
        } catch (Error e) {
            finish(evaluation, startedNanos, failed(e, start));
            throw e;
        }
    }

    private void finish(CompletableFuture<CheckResult> evaluation, long startedNanos, CheckResult result) {
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            // the late answer of an evaluation that exceeded its time-out belongs to a probe that already got DOWN: it
            // never enters the cache
            if (now - startedNanos <= timeoutNanos) {
                lastResult = result;
                lastResultNanos = now;
            }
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
