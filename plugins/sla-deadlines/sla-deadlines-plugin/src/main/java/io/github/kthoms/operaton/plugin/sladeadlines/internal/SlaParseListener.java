/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import java.util.Map;
import java.util.Optional;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.operaton.bpm.engine.impl.pvm.process.ActivityImpl;
import org.operaton.bpm.engine.impl.pvm.process.ScopeImpl;
import org.operaton.bpm.engine.impl.task.TaskDefinition;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * Completes what the {@link SlaModelRewriter} started: it replaces the placeholder of each SLA timeout task listener
 * by the listener that reports the breach, and adds the listeners of the process SLA (the declared one, or the default
 * of the process key). Immutable after construction.
 */
public final class SlaParseListener implements BpmnParseListener {

    private final SlaTimers timers;
    private final SlaDispatcher dispatcher;
    private final Map<String, String> defaultSlas;
    private final boolean enabled;

    /**
     * @param timers creates and removes the breach job of a process SLA
     * @param dispatcher delivers the breaches
     * @param defaultSlas duration text by process definition key, used when the process declares no SLA itself
     * @param enabled false when the plugin is disabled: the listeners stay (jobs that exist still resolve their
     *     listener) but no process SLA is scheduled and breaches are not reported
     */
    public SlaParseListener(
            SlaTimers timers, SlaDispatcher dispatcher, Map<String, String> defaultSlas, boolean enabled) {
        this.timers = timers;
        this.dispatcher = dispatcher;
        this.defaultSlas = Map.copyOf(defaultSlas);
        this.enabled = enabled;
    }

    @Override
    public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
        String key = processDefinition.getKey();
        Optional<SlaSpec> declared = SlaProperties.read(processElement, SlaScope.PROCESS, key, key);
        SlaSpec spec = declared.orElseGet(() -> defaultFor(key));
        if (spec == null) {
            return;
        }
        if (!DurationText.isExpression(spec.duration())) {
            timers.resolveDeadline(spec.duration(), "SLA '" + spec.name() + "' of process '" + key + "'");
        }
        try {
            new SlaJobConfiguration(spec.name(), "x".repeat(64), spec.duration()).toCanonicalString();
        } catch (SlaDeadlinesException e) {
            throw new SlaDeadlinesException("process '" + key + "': " + e.getMessage(), e);
        }
        ProcessSlaListener listener = new ProcessSlaListener(timers, spec, enabled);
        processDefinition.addBuiltInListener(ExecutionListener.EVENTNAME_START, listener);
        processDefinition.addBuiltInListener(ExecutionListener.EVENTNAME_END, listener);
    }

    private SlaSpec defaultFor(String key) {
        String duration = defaultSlas.get(key);
        return duration == null ? null : new SlaSpec(SlaScope.PROCESS, "process", duration, key);
    }

    @Override
    public void parseUserTask(Element userTaskElement, ScopeImpl scope, ActivityImpl activity) {
        String processKey = ((ProcessDefinitionEntity) scope.getProcessDefinition()).getKey();
        Optional<SlaSpec> declared = SlaProperties.read(userTaskElement, SlaScope.TASK, activity.getId(), processKey);
        if (declared.isEmpty()) {
            return;
        }
        SlaSpec spec = declared.get();
        if (!(activity.getActivityBehavior() instanceof UserTaskActivityBehavior behavior)) {
            throw new SlaDeadlinesException("user task '" + activity.getId() + "' of process '" + processKey
                    + "' has no user task behavior, cannot attach its SLA");
        }
        TaskDefinition definition = behavior.getTaskDefinition();
        if (definition.getTimeoutTaskListener(spec.timeoutListenerId()) == null) {
            throw new SlaDeadlinesException("user task '" + activity.getId() + "' of process '" + processKey
                    + "' declares an SLA but the engine's BPMN parse did not create its timeout listener '"
                    + spec.timeoutListenerId()
                    + "': the engine does not use the parse factory of the SLA deadlines plugin");
        }
        definition.addTimeoutTaskListener(spec.timeoutListenerId(), new TaskSlaListener(dispatcher, spec));
    }
}
