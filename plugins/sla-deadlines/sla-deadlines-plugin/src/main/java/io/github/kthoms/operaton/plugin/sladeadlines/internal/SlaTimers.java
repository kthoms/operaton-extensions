/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.util.Date;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.persistence.entity.MessageEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates and removes the breach job of a process SLA, and resolves deadlines. Every use of an engine internal type
 * that is not public API ({@code MessageEntity}, {@code JobManager}, {@code ExecutionEntity}) is in this class, so a
 * minor that changes them has one place to fix. Stateless apart from the engine configuration it reads lazily, safe to
 * share between threads.
 *
 * <p>The job of a process SLA is a message job with a due date that is bound to nothing: no execution, no process
 * instance id, no process definition id, no deployment id; only the process instance id in its configuration. The
 * engine moves, deletes and re-attaches the jobs of an execution as a side effect of concurrency (a parallel fork and
 * join, a non-interrupting event sub process, an interrupting one, a modification), and it reads, migrates or refuses
 * the jobs of a process instance by their process instance id. A job that carries none of these is left alone by all of
 * it. What that means:
 *
 * <ul>
 *   <li>The job is deleted by the built-in {@code end} listener of the process (normal end, cancellation, deletion,
 *       also with skipped custom listeners); a modification in progress is not an end. A job that is left behind
 *       anyway (a modification that ends the instance) is dropped by the handler when it is due.
 *   <li>A process instance migration does not touch it; it keeps its deadline on the new definition.
 *   <li>Suspending the instance or the definition does not suspend it: the clock of a process SLA runs while the
 *       instance exists. With no deployment id, a job executor that is aware of deployments acquires it.
 * </ul>
 *
 * <p>The task SLA is not handled here: it is a timeout task listener the engine runs, see {@link SlaModelRewriter}.
 */
public final class SlaTimers {

    private static final Logger LOG = LoggerFactory.getLogger(SlaTimers.class);

    private final ProcessEngineConfigurationImpl configuration;

    /** @param configuration the engine configuration, read lazily: the calendar manager may be replaced by a plugin */
    public SlaTimers(ProcessEngineConfigurationImpl configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * Resolves a literal duration to the deadline, as the engine resolves a timer duration: through the engine's
     * business calendar manager, so a business calendar plugin that is installed applies.
     *
     * @param durationText a text accepted by {@link DurationText#require}
     * @param where what declares it, for the message
     * @throws SlaDeadlinesException if the engine cannot resolve the text (for example an unknown calendar)
     */
    public Date resolveDeadline(String durationText, String where) {
        BusinessCalendarManager manager = configuration.getBusinessCalendarManager();
        if (manager == null) {
            throw new SlaDeadlinesException(where + ": the engine has no business calendar manager yet");
        }
        BusinessCalendar calendar = manager.getBusinessCalendar(DurationBusinessCalendar.NAME);
        try {
            Date deadline = calendar.resolveDuedate(durationText);
            if (deadline == null) {
                throw new SlaDeadlinesException(
                        where + ": the business calendar resolved '" + durationText + "' to no date");
            }
            return deadline;
        } catch (SlaDeadlinesException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SlaDeadlinesException(
                    where + ": cannot resolve duration '" + durationText + "': " + e.getMessage(), e);
        }
    }

    /** Schedules the breach job of a process instance SLA; call when the process instance starts. */
    public void scheduleProcess(SlaSpec spec, DelegateExecution execution) {
        ExecutionEntity entity = entity(execution, spec);
        String text = durationOf(spec, entity);
        Date deadline = resolveDeadline(text, "SLA '" + spec.name() + "' of process instance " + entity.getId());
        SlaJobConfiguration job = new SlaJobConfiguration(spec.name(), entity.getProcessInstanceId(), spec.duration());
        MessageEntity message = new MessageEntity();
        message.setJobHandlerType(SlaBreachJobHandler.TYPE);
        message.setJobHandlerConfiguration(job);
        message.setDuedate(deadline);
        message.setExclusive(false);
        message.setRetries(configuration.getDefaultNumberOfRetries());
        message.setTenantId(entity.getTenantId());
        CommandContext commandContext = Context.getCommandContext();
        commandContext.getJobManager().send(message);
        commandContext.registerCommandContextListener(
                new RemoveWithEndedInstance(message, entity.getProcessInstanceId()));
        LOG.debug(
                "Scheduled the breach job {} of SLA '{}' for {} on process instance {}",
                message.getId(),
                spec.name(),
                deadline,
                entity.getProcessInstanceId());
    }

    /**
     * Removes the breach job of a process SLA; call when the process instance ends or is deleted. While a process
     * instance modification runs, the engine fires the process' end listeners when it cancels the whole process scope
     * and then restarts it; the instance goes on then, so nothing is removed.
     */
    public void cancelProcess(SlaSpec spec, DelegateExecution execution) {
        if (execution instanceof ExecutionEntity entity && entity.isPreserveScope()) {
            return;
        }
        CommandContext commandContext = Context.getCommandContext();
        String configurationText = new SlaJobConfiguration(
                        spec.name(), execution.getProcessInstanceId(), spec.duration())
                .toCanonicalString();
        Set<JobEntity> found = new HashSet<>(commandContext
                .getJobManager()
                .findJobsByConfiguration(SlaBreachJobHandler.TYPE, configurationText, execution.getTenantId()));
        for (JobEntity job : found) {
            LOG.debug(
                    "Removing the breach job {} of SLA '{}' of process instance {}",
                    job.getId(),
                    spec.name(),
                    execution.getProcessInstanceId());
            job.delete();
        }
    }

    private String durationOf(SlaSpec spec, ExecutionEntity scope) {
        if (!DurationText.isExpression(spec.duration())) {
            return spec.duration();
        }
        String where =
                "SLA '" + spec.name() + "' on '" + spec.elementId() + "' property '" + SlaProperties.DURATION + "'";
        Object value;
        try {
            Expression expression = configuration.getExpressionManager().createExpression(spec.duration());
            value = expression.getValue(scope);
        } catch (RuntimeException e) {
            throw new SlaDeadlinesException(
                    where + ": cannot evaluate '" + spec.duration() + "': " + e.getMessage(), e);
        }
        if (!(value instanceof CharSequence)) {
            throw new SlaDeadlinesException(where + ": '" + spec.duration() + "' evaluated to "
                    + (value == null ? "null" : value.getClass().getName())
                    + ", expected a duration text such as PT4H");
        }
        return DurationText.require(value.toString(), where);
    }

    private static ExecutionEntity entity(DelegateExecution execution, SlaSpec spec) {
        if (execution instanceof ExecutionEntity entity) {
            return entity;
        }
        throw new SlaDeadlinesException("SLA '" + spec.name() + "' on '" + spec.elementId()
                + "': expected an ExecutionEntity but the engine passed "
                + (execution == null ? "null" : execution.getClass().getName()));
    }

    /**
     * A process that starts and ends in one command has not written its job yet when the end listener looks for it. This
     * listener runs when the command ends, before the engine writes to the database, and removes the job of an instance
     * that is gone by then.
     */
    private static final class RemoveWithEndedInstance implements CommandContextListener {

        private final MessageEntity message;
        private final String processInstanceId;

        RemoveWithEndedInstance(MessageEntity message, String processInstanceId) {
            this.message = message;
            this.processInstanceId = processInstanceId;
        }

        @Override
        public void onCommandContextClose(CommandContext commandContext) {
            ExecutionEntity instance = commandContext.getExecutionManager().findExecutionById(processInstanceId);
            if (instance == null || instance.isEnded()) {
                message.delete();
            }
        }

        @Override
        public void onCommandFailed(CommandContext commandContext, Throwable t) {
            // the command failed: nothing was written, nothing to remove (the engine reports the failure)
        }
    }
}
