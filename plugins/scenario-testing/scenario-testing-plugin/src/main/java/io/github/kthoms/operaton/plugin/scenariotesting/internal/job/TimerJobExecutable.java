/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.job;

import io.github.kthoms.operaton.plugin.scenariotesting.internal.JobExecutable;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Time;
import java.util.Date;
import org.operaton.bpm.engine.runtime.Job;

/**
 * @author Martin Schimak
 */
public class TimerJobExecutable extends JobExecutable {

    public TimerJobExecutable(ProcessRunnerImpl runner, Job job) {
        super(runner, job);
    }

    @Override
    public Date isExecutableAt() {
        return Time.correct(delegate.getDuedate());
    }

    @Override
    public void executeJob() {
        Time.set(isExecutableAt());
        super.executeJob();
    }
}
