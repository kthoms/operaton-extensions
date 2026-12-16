/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import io.github.kthoms.operaton.plugin.healthprobes.internal.BoundedRunner;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The health checks of one process engine, by name. Every check is bounded by a time-out: a check that
 * does not finish in time reports {@link HealthStatus#DOWN} instead of hanging the caller. Results of the
 * database checks are reused for the configured cache time. After the engine was closed every check
 * reports DOWN without touching the engine. Obtain the instance from {@link HealthProbesPlugin#getHealthChecks()}.
 * Thread-safe.
 */
public final class HealthChecks {

    /** The job executor of the engine is running. */
    public static final String JOB_EXECUTOR = "jobExecutor";

    /** The engine's database answers a query. */
    public static final String DATABASE = "database";

    /** The expected deployments are loaded. */
    public static final String DEPLOYMENTS = "deployments";

    /** The number of jobs without retries left is within the threshold. */
    public static final String FAILED_JOBS = "failedJobs";

    /** All check names, in the order {@link #checkAll()} reports them. */
    public static final List<String> NAMES = List.of(JOB_EXECUTOR, DATABASE, DEPLOYMENTS, FAILED_JOBS);

    private final Map<String, BoundedRunner> runners = new LinkedHashMap<>();
    private final BooleanSupplier engineClosed;
    private final Runnable onEngineClosed;

    HealthChecks(List<BoundedRunner> checks, BooleanSupplier engineClosed, Runnable onEngineClosed) {
        for (BoundedRunner runner : checks) {
            runners.put(runner.name(), runner);
        }
        this.engineClosed = engineClosed;
        this.onEngineClosed = onEngineClosed;
    }

    /** The names of the checks, see {@link #NAMES}. */
    public List<String> names() {
        return List.copyOf(runners.keySet());
    }

    /**
     * Runs one check.
     *
     * @throws IllegalArgumentException if there is no check of that name
     */
    public CheckResult check(String name) {
        BoundedRunner runner = runner(name);
        if (closed()) {
            return closedResult(name);
        }
        return runner.run();
    }

    /** Runs all checks concurrently; the call lasts at most the longest time-out. */
    public List<CheckResult> checkAll() {
        if (closed()) {
            return runners.keySet().stream().map(HealthChecks::closedResult).toList();
        }
        return await(start(runners.keySet()));
    }

    /**
     * Starts the named checks concurrently without waiting. A later {@link #check(String)} of one of them joins the
     * running evaluation, so the time bound of a group of checks queried one after another is the longest time-out, not
     * the sum.
     *
     * @throws IllegalArgumentException if a name is unknown
     */
    public void prefetch(Collection<String> names) {
        for (String name : names) {
            runner(name);
        }
        if (!closed()) {
            start(names);
        }
    }

    private List<BoundedRunner.Pending> start(Collection<String> names) {
        List<BoundedRunner.Pending> pending = new ArrayList<>();
        for (String name : names) {
            pending.add(runners.get(name).start());
        }
        return pending;
    }

    private static List<CheckResult> await(List<BoundedRunner.Pending> pending) {
        List<CheckResult> results = new ArrayList<>();
        for (BoundedRunner.Pending p : pending) {
            results.add(p.await());
        }
        return List.copyOf(results);
    }

    private boolean closed() {
        if (engineClosed.getAsBoolean()) {
            onEngineClosed.run();
            return true;
        }
        return false;
    }

    private static CheckResult closedResult(String name) {
        return new CheckResult(name, HealthStatus.DOWN, "the process engine is closed", Duration.ZERO);
    }

    private BoundedRunner runner(String name) {
        BoundedRunner runner = runners.get(name);
        if (runner == null) {
            throw new IllegalArgumentException(
                    "Unknown health check '" + name + "'; the checks are " + runners.keySet());
        }
        return runner;
    }
}
