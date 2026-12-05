/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.PropertyEntity;
import org.operaton.bpm.engine.impl.persistence.entity.TimerEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The timer job that drives the scheduled sweep. One chain of timer jobs exists per engine: each run
 * first schedules the next timer, then sweeps, both in the job's transaction, so a failing run rolls
 * back the next timer and is retried by the job executor (an incident when the retries are
 * exhausted, which pauses the chain until an operator fixes the cause and retries the job; the sweep
 * that runs then reports history that cleanup removed in the meantime, see {@link Sweeper}).
 *
 * <p>The timer carries its interval, so whichever node of a cluster runs it keeps the chain alive: a
 * node without a {@code sweepInterval} reschedules with the carried interval (and warns, since all
 * nodes should share one sweep configuration). The chain only ends when the timer job is deleted.
 *
 * <p>Thread-safe: it holds only immutable state.
 */
public final class SweepJobHandler implements JobHandler<SweepJobHandler.Configuration> {

    /** The job handler type of the sweep timer. */
    public static final String TYPE = "history-archive-s3-sweep";

    /** Name of the property row that serialises the creation of the first timer across nodes. */
    static final String BOOTSTRAP_PROPERTY = "history-archive-s3.sweep.bootstrap";

    private static final Logger LOG = LoggerFactory.getLogger(SweepJobHandler.class);

    /** The configuration of the sweep job: the interval of the schedule that created it. */
    public static final class Configuration implements JobHandlerConfiguration {
        private final Duration interval;

        Configuration(Duration interval) {
            this.interval = Objects.requireNonNull(interval, "interval");
        }

        /** The interval of the schedule. */
        public Duration interval() {
            return interval;
        }

        @Override
        public String toCanonicalString() {
            return interval.toString();
        }
    }

    private final Settings settings;
    private final Sweeper sweeper;

    public SweepJobHandler(Settings settings, Sweeper sweeper) {
        this.settings = settings;
        this.sweeper = sweeper;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public void execute(
            Configuration configuration, ExecutionEntity execution, CommandContext commandContext, String tenantId) {
        Duration interval = settings.sweepInterval();
        if (interval == null) {
            interval = configuration.interval();
            LOG.warn(
                    "This node has no sweepInterval, but it runs the cluster's archive sweep timer: it keeps the chain"
                            + " with the timer's interval {}; give all nodes the same sweep configuration, and delete the"
                            + " timer job (ManagementService.deleteJob) to end the scheduled sweep",
                    interval);
        } else if (!interval.equals(configuration.interval())) {
            LOG.warn(
                    "The archive sweep timer was scheduled with the interval {}, this node has {}: the next timer uses"
                            + " {}; give all nodes the same sweep configuration",
                    configuration.interval(),
                    interval,
                    interval);
        }
        scheduleNext(commandContext, interval);
        sweeper.sweep(commandContext);
    }

    @Override
    public Configuration newConfiguration(String canonicalString) {
        try {
            return new Configuration(Duration.parse(canonicalString));
        } catch (DateTimeParseException | NullPointerException e) {
            throw new ProcessEngineException(
                    "The archive sweep timer carries the configuration '" + canonicalString
                            + "', which is not an ISO 8601 duration; delete the timer job, a node with a sweepInterval"
                            + " schedules a new one at its start",
                    e);
        }
    }

    private void scheduleNext(CommandContext commandContext, Duration interval) {
        Date due = new Date(ClockUtil.getCurrentTime().getTime() + interval.toMillis());
        TimerEntity timer = new TimerEntity();
        timer.setJobHandlerType(TYPE);
        timer.setJobHandlerConfiguration(new Configuration(interval));
        timer.setDuedate(due);
        commandContext.getJobManager().schedule(timer);
    }

    /**
     * Schedules the first timer if no sweep timer exists. Safe to call on every node at startup: the
     * row of {@link #BOOTSTRAP_PROPERTY} is updated in the same transaction, so of two nodes that race,
     * one fails with an optimistic locking error and finds the other's timer afterwards.
     *
     * @param commandContext the running command
     * @return {@code true} if this call scheduled the timer
     */
    public boolean ensureScheduled(CommandContext commandContext) {
        PropertyEntity lock = commandContext.getPropertyManager().findPropertyById(BOOTSTRAP_PROPERTY);
        String stamp = Long.toString(ClockUtil.getCurrentTime().getTime());
        if (lock == null) {
            commandContext.getDbEntityManager().insert(new PropertyEntity(BOOTSTRAP_PROPERTY, stamp));
        } else {
            lock.setValue(stamp);
        }
        if (exists(commandContext)) {
            return false;
        }
        scheduleNext(commandContext, settings.sweepInterval());
        LOG.info("Scheduled the archive sweep every {}", settings.sweepInterval());
        return true;
    }

    /** Whether a sweep timer (waiting, locked or failed) exists. */
    public boolean exists(CommandContext commandContext) {
        List<Job> jobs = commandContext.getJobManager().findJobsByHandlerType(TYPE);
        return !jobs.isEmpty();
    }
}
