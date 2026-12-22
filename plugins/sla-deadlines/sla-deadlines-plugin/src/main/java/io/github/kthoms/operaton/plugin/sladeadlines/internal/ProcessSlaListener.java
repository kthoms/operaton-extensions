/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;

/**
 * Schedules the SLA of a process instance when it starts and removes its breach job when it ends. Immutable, safe
 * under the job executor.
 */
final class ProcessSlaListener implements ExecutionListener {

    private final SlaTimers timers;
    private final SlaSpec spec;
    private final boolean schedule;

    /** @param schedule false when the plugin is disabled: nothing is scheduled, a job that exists is still removed */
    ProcessSlaListener(SlaTimers timers, SlaSpec spec, boolean schedule) {
        this.timers = timers;
        this.spec = spec;
        this.schedule = schedule;
    }

    @Override
    public void notify(DelegateExecution execution) {
        switch (execution.getEventName()) {
            case EVENTNAME_START -> {
                if (schedule) {
                    timers.scheduleProcess(spec, execution);
                }
            }
            case EVENTNAME_END -> timers.cancelProcess(spec, execution);
            default ->
                throw new SlaDeadlinesException("the SLA listener of process '" + spec.elementId()
                        + "' received the unexpected event '" + execution.getEventName() + "'");
        }
    }
}
