/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.delegate.TaskListener;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The timeout task listener that reports the breach of a user task SLA. The engine creates the timer job when the task
 * is created and runs this listener when it is due; the engine also deletes the job when the task completes or is
 * cancelled, moves it with the task and migrates it. Immutable, safe under the job executor.
 */
final class TaskSlaListener implements TaskListener {

    private static final Logger LOG = LoggerFactory.getLogger(TaskSlaListener.class);

    private final SlaDispatcher dispatcher;
    private final SlaSpec spec;

    TaskSlaListener(SlaDispatcher dispatcher, SlaSpec spec) {
        this.dispatcher = dispatcher;
        this.spec = spec;
    }

    @Override
    public void notify(DelegateTask task) {
        if (!EVENTNAME_TIMEOUT.equals(task.getEventName())) {
            throw new SlaDeadlinesException("the SLA listener of task '" + spec.elementId()
                    + "' received the unexpected event '" + task.getEventName() + "'");
        }
        if (dispatcher.isQuiet()) {
            LOG.info(
                    "SLA deadlines are disabled: the timer of SLA '{}' of task {} fired without a report",
                    spec.name(),
                    task.getId());
            return;
        }
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext.getCurrentJob();
        if (!(task.getExecution() instanceof ExecutionEntity execution)) {
            throw new SlaDeadlinesException("SLA '" + spec.name() + "' of task " + task.getId()
                    + ": expected an ExecutionEntity but the engine passed " + task.getExecution());
        }
        dispatcher.dispatch(
                new SlaBreach(
                        commandContext.getProcessEngineConfiguration().getProcessEngineName(),
                        SlaScope.TASK,
                        spec.name(),
                        spec.duration(),
                        execution.getProcessDefinition().getKey(),
                        execution.getProcessDefinitionId(),
                        execution.getProcessInstanceId(),
                        execution.getProcessBusinessKey(),
                        task.getTenantId(),
                        spec.elementId(),
                        task.getId(),
                        task.getName(),
                        task.getAssignee(),
                        job.getDuedate().toInstant(),
                        ClockUtil.getCurrentTime().toInstant()),
                commandContext);
    }
}
