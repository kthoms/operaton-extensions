/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Removes the historic job log rows of a process SLA job. The job carries no process instance id and no execution, so
 * the engine gives its log rows no process instance id, no root process instance id and no removal time, and history
 * cleanup never reaches them: without this class every process SLA would leave two or more rows in
 * {@code ACT_HI_JOB_LOG} for ever.
 *
 * <p>This is the only use of {@code HistoricJobLogManager#deleteHistoricJobLogByJobId} (engine internal, not public
 * API, identical in Operaton 2.0.0, 2.1.6 and 2.2.2). The risk: a minor that renames or removes it breaks the build of
 * that minor, which is the signal to fix it here. The call queues a bulk delete; the engine runs bulk deletes after
 * the inserts of the same command, so it also removes the row that the success or delete event of this very command
 * writes (a test per minor asserts zero rows at history level full).
 */
final class SlaJobLog {

    private SlaJobLog() {}

    /** Queues the removal of every log row of the job; a no-op below history level that writes job logs. */
    static void purge(JobEntity job) {
        Context.getCommandContext().getHistoricJobLogManager().deleteHistoricJobLogByJobId(job.getId());
    }
}
