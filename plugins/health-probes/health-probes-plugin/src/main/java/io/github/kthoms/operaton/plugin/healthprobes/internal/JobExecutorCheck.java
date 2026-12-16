/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import java.lang.reflect.Field;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.operaton.bpm.engine.impl.jobexecutor.RuntimeContainerJobExecutor;

/**
 * The job executor is running and its acquisition thread is alive. A node that does not execute jobs is configured
 * with {@code required=false} and is UP. The engine's {@code jobExecutorActivate} setting is not consulted here: the
 * plugin derives the default of {@code required} from it, and Operaton's Spring Boot starter builds the engine with it
 * {@code false} and starts the executor when the application is ready.
 *
 * <p>{@code JobExecutor.isActive()} stays true when the acquisition thread died, so the thread is looked at too. The
 * thread is a protected field of {@link JobExecutor} without getter; reading it is isolated in this class, and an
 * engine version without the field stops the engine at start-up instead of weakening the check silently.
 */
public final class JobExecutorCheck implements Check {

    private static final String THREAD_FIELD = "jobAcquisitionThread";

    private final ProcessEngineConfigurationImpl configuration;
    private final boolean required;
    private final Field acquisitionThread;

    public JobExecutorCheck(ProcessEngineConfigurationImpl configuration, boolean required) {
        this.configuration = configuration;
        this.required = required;
        this.acquisitionThread = required ? threadField() : null;
    }

    private static Field threadField() {
        try {
            Field field = JobExecutor.class.getDeclaredField(THREAD_FIELD);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException(
                    "This Operaton version has no accessible field JobExecutor." + THREAD_FIELD
                            + "; the health check of the job acquisition thread cannot work",
                    e);
        }
    }

    @Override
    public String name() {
        return "jobExecutor";
    }

    @Override
    public Outcome evaluate() throws IllegalAccessException {
        if (!required) {
            return Outcome.up("the job executor is not required on this node (jobExecutorRequired=false)");
        }
        JobExecutor executor = configuration.getJobExecutor();
        if (executor == null) {
            return Outcome.down("the engine has no job executor (jobExecutorRequired=true)");
        }
        if (!executor.isActive()) {
            return Outcome.down("job executor is stopped");
        }
        Thread thread = (Thread) acquisitionThread.get(executor);
        if (thread == null) {
            if (executor instanceof RuntimeContainerJobExecutor) {
                return Outcome.up("job executor is active (acquisition is managed by the container)");
            }
            return Outcome.down("job executor is active but has no acquisition thread");
        }
        if (!thread.isAlive()) {
            return Outcome.down("job executor is active but its acquisition thread is not alive");
        }
        return Outcome.up("job executor is active");
    }
}
