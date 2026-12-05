/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Log.Action;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.runtime.Job;

/**
 * @author Martin Schimak
 */
public abstract class JobExecutable extends AbstractExecutable<Job> {

    protected JobExecutable(ProcessRunnerImpl runner, Job job) {
        super(runner);
        this.delegate = job;
    }

    @Override
    public String getExecutionId() {
        return delegate.getExecutionId();
    }

    @Override
    protected Job getDelegate() {
        return getManagementService().createJobQuery().jobId(delegate.getId()).singleResult();
    }

    protected void executeJob() {
        log();
        getManagementService().executeJob(delegate.getId());
    }

    @Override
    public void execute() {
        executeJob();
        runner.setExecuted();
    }

    @Override
    public int compareTo(AbstractExecutable other) {
        int compare = super.compareTo(other);
        return compare == 0
                ? ID_COMPARATOR.compare(delegate.getId(), ((JobExecutable) other).delegate.getId())
                : compare;
    }

    private void log() {
        JobEntity entity = (JobEntity) delegate;
        String type = entity.getJobHandlerType();
        String config = entity.getJobHandlerConfigurationRaw();
        Action.Executing_Job.log(
                type,
                config,
                null,
                getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionId(runner.processInstance.getProcessDefinitionId())
                        .singleResult()
                        .getKey(),
                runner.processInstance.getId(),
                null,
                null);
    }
}
