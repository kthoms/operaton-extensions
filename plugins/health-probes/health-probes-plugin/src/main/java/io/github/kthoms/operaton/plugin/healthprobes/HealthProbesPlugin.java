/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import io.github.kthoms.operaton.plugin.healthprobes.internal.BoundedRunner;
import io.github.kthoms.operaton.plugin.healthprobes.internal.DatabaseCheck;
import io.github.kthoms.operaton.plugin.healthprobes.internal.DeploymentsCheck;
import io.github.kthoms.operaton.plugin.healthprobes.internal.FailedJobsCheck;
import io.github.kthoms.operaton.plugin.healthprobes.internal.JobExecutorCheck;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Process engine plugin that provides {@link HealthChecks}: the job executor is running, the database
 * answers, the expected deployments are loaded and the failed-job backlog is within a threshold. Every
 * check is bounded by a time-out, so a liveness or readiness probe built on it cannot hang.
 *
 * <p>Register one instance per process engine; configure it through the setters before the engine is
 * built, invalid values make the engine refuse to start. The checks are available from
 * {@link #getHealthChecks()} once the engine is built. The instance is thread-safe once the engine is
 * running; call {@link #close()} to stop its worker threads. The threads are daemon threads that end after
 * five seconds of idleness, and the plugin closes itself when the engine was closed: the next probe notices it,
 * reports DOWN without querying and stops the threads.
 */
public class HealthProbesPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Upper bound of a time-out and of the cache time, in milliseconds. */
    public static final long MAX_TIMEOUT_MILLIS = 60_000;

    /** Upper bound of the failed-job threshold (the check fetches at most threshold + 1 rows). */
    public static final long MAX_FAILED_JOB_THRESHOLD = 100_000;

    private long databaseTimeoutMillis = 2_000;
    private long checkTimeoutMillis = 2_000;
    private Boolean jobExecutorRequired;
    private long cacheTtlMillis = 5_000;
    private long failedJobThreshold = 100;
    private int minimumDeployments = 0;
    private List<String> requiredProcessDefinitionKeys = List.of();

    private ProcessEngineConfigurationImpl configuration;
    private ExecutorService executor;
    private volatile HealthChecks healthChecks;

    // ---- lifecycle ------------------------------------------------------------------------

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (this.configuration != null && this.configuration != configuration) {
            throw new IllegalStateException(
                    "A HealthProbesPlugin instance serves one process engine; create one per engine");
        }
        validate();
        this.configuration = configuration;
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine engine) {
        if (healthChecks != null) {
            throw new IllegalStateException("The HealthProbesPlugin already serves process engine '" + engine.getName()
                    + "'; create one plugin instance per engine");
        }
        AtomicInteger threads = new AtomicInteger();
        String engineName = engine.getName();
        ProcessEngineImpl engineImpl = (ProcessEngineImpl) engine;
        executor = new ThreadPoolExecutor(
                0, Integer.MAX_VALUE, 5, TimeUnit.SECONDS, new SynchronousQueue<>(), runnable -> {
                    Thread thread = new Thread(
                            runnable, "operaton-health-probes-" + engineName + "-" + threads.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        boolean executorRequired =
                jobExecutorRequired != null ? jobExecutorRequired : configuration.isJobExecutorActivate();
        List<BoundedRunner> runners = new ArrayList<>();
        runners.add(new BoundedRunner(
                new JobExecutorCheck(configuration, executorRequired), checkTimeoutMillis, 0, executor));
        runners.add(new BoundedRunner(
                new DatabaseCheck(engine.getManagementService()), databaseTimeoutMillis, cacheTtlMillis, executor));
        runners.add(new BoundedRunner(
                new DeploymentsCheck(engine.getRepositoryService(), minimumDeployments, requiredProcessDefinitionKeys),
                databaseTimeoutMillis,
                cacheTtlMillis,
                executor));
        runners.add(new BoundedRunner(
                new FailedJobsCheck(engine.getManagementService(), failedJobThreshold),
                databaseTimeoutMillis,
                cacheTtlMillis,
                executor));
        healthChecks = new HealthChecks(runners, () -> engineClosed(engineImpl), this::close);
    }

    /**
     * The health checks of the engine this plugin was registered with.
     *
     * @throws IllegalStateException if the engine has not been built yet
     */
    public HealthChecks getHealthChecks() {
        HealthChecks checks = healthChecks;
        if (checks == null) {
            throw new IllegalStateException(
                    "The process engine has not been built yet; the health checks exist after the engine started");
        }
        return checks;
    }

    /** True once the process engine was built and {@link #getHealthChecks()} can be called. */
    public boolean isEngineStarted() {
        return healthChecks != null;
    }

    /** Stops the worker threads. Checks started afterwards report DOWN. Idempotent; also called when the engine closed. */
    @Override
    public synchronized void close() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    /** The engine unregisters itself from its job executor when it is closed. */
    private boolean engineClosed(ProcessEngineImpl engine) {
        var jobExecutor = engine.getProcessEngineConfiguration().getJobExecutor();
        return jobExecutor != null && !jobExecutor.hasRegisteredEngine(engine);
    }

    private void validate() {
        requireTimeout("databaseTimeoutMillis", databaseTimeoutMillis);
        requireTimeout("checkTimeoutMillis", checkTimeoutMillis);
        if (cacheTtlMillis < 0 || cacheTtlMillis > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException("cacheTtlMillis must be between 0 and " + MAX_TIMEOUT_MILLIS
                    + " milliseconds, was " + cacheTtlMillis);
        }
        if (failedJobThreshold < 0 || failedJobThreshold > MAX_FAILED_JOB_THRESHOLD) {
            throw new IllegalArgumentException("failedJobThreshold must be between 0 and " + MAX_FAILED_JOB_THRESHOLD
                    + ", was " + failedJobThreshold);
        }
        if (minimumDeployments < 0) {
            throw new IllegalArgumentException("minimumDeployments must be >= 0, was " + minimumDeployments);
        }
        for (String key : requiredProcessDefinitionKeys) {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("requiredProcessDefinitionKeys must not contain blank entries: "
                        + requiredProcessDefinitionKeys);
            }
        }
    }

    private static void requireTimeout(String property, long value) {
        if (value < 1 || value > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(
                    property + " must be between 1 and " + MAX_TIMEOUT_MILLIS + " milliseconds, was " + value);
        }
    }

    // ---- configuration --------------------------------------------------------------------

    /**
     * Time-out of the checks that query the database ({@code database}, {@code deployments},
     * {@code failedJobs}), in milliseconds, 1 to {@value #MAX_TIMEOUT_MILLIS}. Default 2000.
     */
    public void setDatabaseTimeoutMillis(long databaseTimeoutMillis) {
        this.databaseTimeoutMillis = databaseTimeoutMillis;
    }

    /** Time-out of the {@code jobExecutor} check, in milliseconds, 1 to {@value #MAX_TIMEOUT_MILLIS}. Default 2000. */
    public void setCheckTimeoutMillis(long checkTimeoutMillis) {
        this.checkTimeoutMillis = checkTimeoutMillis;
    }

    /**
     * The {@code jobExecutor} check is DOWN while the job executor is not running (or its acquisition thread is dead).
     * Set to false on a node that does not execute jobs (the check is then UP). Default: the engine's
     * {@code jobExecutorActivate}; a Spring Boot application sets it from {@code operaton.bpm.job-execution.enabled}.
     */
    public void setJobExecutorRequired(boolean jobExecutorRequired) {
        this.jobExecutorRequired = jobExecutorRequired;
    }

    /**
     * Milliseconds for which the results of the database checks ({@code database}, {@code deployments},
     * {@code failedJobs}) are reused, 0 to {@value #MAX_TIMEOUT_MILLIS}; 0 queries on every probe. Default 5000. The
     * {@code jobExecutor} check is never cached.
     */
    public void setCacheTtlMillis(long cacheTtlMillis) {
        this.cacheTtlMillis = cacheTtlMillis;
    }

    /**
     * The {@code failedJobs} check is DOWN when more jobs than this have no retries left. Default 100, 0 to
     * {@value #MAX_FAILED_JOB_THRESHOLD}.
     */
    public void setFailedJobThreshold(long failedJobThreshold) {
        this.failedJobThreshold = failedJobThreshold;
    }

    /** The {@code deployments} check is DOWN when fewer deployments than this exist. Default 0, at least 0. */
    public void setMinimumDeployments(int minimumDeployments) {
        this.minimumDeployments = minimumDeployments;
    }

    /** The {@code deployments} check is DOWN when one of these process definition keys is not deployed. Default none. */
    public void setRequiredProcessDefinitionKeys(List<String> requiredProcessDefinitionKeys) {
        this.requiredProcessDefinitionKeys = List.copyOf(new ArrayList<>(
                Objects.requireNonNull(requiredProcessDefinitionKeys, "requiredProcessDefinitionKeys")));
    }

    /**
     * {@link #setRequiredProcessDefinitionKeys} for {@code bpm-platform.xml}, which can only pass text (the engine
     * converts only int, long, float and boolean properties): a comma-separated list.
     */
    public void setRequiredProcessDefinitionKeysCsv(String csv) {
        setRequiredProcessDefinitionKeys(PropertyText.csv("requiredProcessDefinitionKeysCsv", csv));
    }

    /** The time-out of the database checks, in milliseconds. */
    public long getDatabaseTimeoutMillis() {
        return databaseTimeoutMillis;
    }

    /** The time-out of the job executor check, in milliseconds. */
    public long getCheckTimeoutMillis() {
        return checkTimeoutMillis;
    }

    /** Whether the job executor must be running; null when derived from the engine's {@code jobExecutorActivate}. */
    public Boolean getJobExecutorRequired() {
        return jobExecutorRequired;
    }

    /** The cache time of the database checks, in milliseconds. */
    public long getCacheTtlMillis() {
        return cacheTtlMillis;
    }

    /** The failed-job threshold. */
    public long getFailedJobThreshold() {
        return failedJobThreshold;
    }

    /** The minimum number of deployments. */
    public int getMinimumDeployments() {
        return minimumDeployments;
    }

    /** The required process definition keys. */
    public List<String> getRequiredProcessDefinitionKeys() {
        return requiredProcessDefinitionKeys;
    }
}
