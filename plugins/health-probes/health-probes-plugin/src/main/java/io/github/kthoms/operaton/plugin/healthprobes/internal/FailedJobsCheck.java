/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import java.util.List;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.runtime.Job;

/**
 * The number of jobs without retries left does not exceed a threshold. The query is bounded: it fetches at most
 * {@code threshold + 1} rows, so it stops as soon as the threshold is exceeded instead of counting the whole backlog.
 * {@code ACT_RU_JOB} has no index on {@code RETRIES_}, so on a table without failed jobs the database still scans it
 * once per evaluation; the result is cached for the configured time to bound that cost.
 */
public final class FailedJobsCheck implements Check {

    private final ManagementService managementService;
    private final long threshold;

    public FailedJobsCheck(ManagementService managementService, long threshold) {
        this.managementService = managementService;
        this.threshold = threshold;
    }

    @Override
    public String name() {
        return "failedJobs";
    }

    @Override
    public Outcome evaluate() {
        List<Job> failed =
                managementService.createJobQuery().noRetriesLeft().listPage(0, Math.toIntExact(threshold + 1));
        if (failed.size() > threshold) {
            return Outcome.down("more than " + threshold + " jobs without retries left (threshold " + threshold + ")");
        }
        return Outcome.up(failed.size() + " jobs without retries left (threshold " + threshold + ")");
    }
}
