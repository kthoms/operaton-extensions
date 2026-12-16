/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Executes the breach job of a process SLA. The job is bound to no execution, so the handler finds the process
 * instance itself. A task SLA has no job handler of its own: it is a timeout task listener of the engine,
 * see {@link TaskSlaListener}. Immutable after construction, safe under the job executor.
 */
public final class SlaBreachJobHandler implements JobHandler<SlaJobConfiguration> {

    /** The job handler type stored with every process SLA breach job. */
    public static final String TYPE = "sla-breach";

    private static final Logger LOG = LoggerFactory.getLogger(SlaBreachJobHandler.class);

    private final SlaDispatcher dispatcher;

    /** @param dispatcher delivers the breach */
    public SlaBreachJobHandler(SlaDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    /**
     * Called by the engine whenever the job is deleted: after it ran, when the instance ended, by an operator. Removes
     * the job's historic log rows, see {@link SlaJobLog}.
     */
    @Override
    public void onDelete(SlaJobConfiguration configuration, JobEntity job) {
        SlaJobLog.purge(job);
    }

    @Override
    public SlaJobConfiguration newConfiguration(String canonicalString) {
        return SlaJobConfiguration.parse(canonicalString);
    }

    @Override
    public void execute(
            SlaJobConfiguration configuration,
            ExecutionEntity execution,
            CommandContext commandContext,
            String tenantId) {
        if (dispatcher.isQuiet()) {
            LOG.info(
                    "SLA deadlines are disabled: the breach job of SLA '{}' of process instance {} completes without a report",
                    configuration.name(),
                    configuration.processInstanceId());
            return;
        }
        ExecutionEntity instance =
                commandContext.getExecutionManager().findExecutionById(configuration.processInstanceId());
        if (instance == null) {
            LOG.warn(
                    "Dropping the breach job of SLA '{}': process instance {} no longer exists",
                    configuration.name(),
                    configuration.processInstanceId());
            return;
        }
        JobEntity job = commandContext.getCurrentJob();
        dispatcher.dispatch(
                new SlaBreach(
                        commandContext.getProcessEngineConfiguration().getProcessEngineName(),
                        SlaScope.PROCESS,
                        configuration.name(),
                        configuration.duration(),
                        instance.getProcessDefinition().getKey(),
                        instance.getProcessDefinitionId(),
                        instance.getProcessInstanceId(),
                        instance.getProcessBusinessKey(),
                        tenantId,
                        null,
                        null,
                        null,
                        null,
                        job.getDuedate().toInstant(),
                        ClockUtil.getCurrentTime().toInstant()),
                commandContext);
    }
}
