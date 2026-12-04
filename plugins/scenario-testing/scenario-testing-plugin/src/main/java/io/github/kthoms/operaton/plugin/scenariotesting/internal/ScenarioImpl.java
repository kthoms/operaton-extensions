/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.ProcessScenario;
import io.github.kthoms.operaton.plugin.scenariotesting.Scenario;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Time;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner.StartableRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngines;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.HistoryLevel;
import org.operaton.bpm.engine.repository.DeploymentBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.Process;

/**
 * @author Martin Schimak
 */
public class ScenarioImpl extends Scenario {

    ProcessEngine processEngine;
    final Executable.Deferreds.Registry deferreds = new Executable.Deferreds.Registry();
    List<AbstractRunner> runners = new ArrayList<AbstractRunner>();
    List<BpmnModelInstance> mockedCallActivities = new ArrayList<>();
    private boolean executed;
    private String deploymentId;

    public ScenarioImpl(ProcessScenario scenario) {
        this.runners.add(new ProcessRunnerImpl(this, scenario));
    }

    protected Scenario execute() {
        try {
            init();
            Time.init();
            List<Executable> executables;
            do {
                executables = new ArrayList<Executable>();
                for (AbstractRunner runner : runners) {
                    executables.addAll(runner.next());
                }
                executables = Executable.Helpers.first(executables);
                if (!executables.isEmpty()) executables.get(0).execute();
            } while (!executables.isEmpty());
        } finally {
            Time.reset();
            cleanup();
        }
        return this;
    }

    @Override
    public ProcessInstance instance(ProcessScenario scenario) {
        List<ProcessInstance> instances = instances(scenario);
        if (instances.size() > 1)
            throw new IllegalStateException(
                    "Scenario executed more than a single process instance based on the scenario provided as a parameter");
        if (instances.isEmpty())
            throw new IllegalArgumentException(
                    "Scenario did not run a process instance for the scenario provided as a parameter");
        return instances.get(0);
    }

    @Override
    public List<ProcessInstance> instances(ProcessScenario scenario) {
        List<ProcessInstance> instances = new ArrayList<ProcessInstance>();
        for (AbstractRunner runner : runners) {
            if (runner instanceof ProcessRunnerImpl) {
                ProcessRunnerImpl processRunner = (ProcessRunnerImpl) runner;
                if (processRunner.scenario == scenario) {
                    instances.add(processRunner.processInstance);
                }
            }
        }
        return instances;
    }

    protected void init() {
        if (executed)
            throw new IllegalStateException("Scenarios may use execute() just once per Scenario.run(). "
                    + "Please create a new Scenario.run().");
        executed = true;
        if (processEngine == null) {
            Map<String, ProcessEngine> processEngines = ProcessEngines.getProcessEngines();
            if (processEngines.size() == 1) {
                init(processEngines.values().iterator().next());
            } else {
                String message = processEngines.size() == 0
                        ? "No ProcessEngine found to be " + "registered with " + ProcessEngines.class.getSimpleName()
                                + "!"
                        : String.format(processEngines.size() + " ProcessEngines initialized. "
                                + "Explicitely initialise engine by calling "
                                + ScenarioImpl.class.getSimpleName() + "(scenario, engine)");
                throw new IllegalStateException(message);
            }
        }
        HistoryLevel level =
                ((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration()).getHistoryLevel();
        if (level.getId() < HistoryLevel.HISTORY_LEVEL_ACTIVITY.getId())
            throw new IllegalStateException(
                    "Scenario runs need history level 'activity' or higher, the engine runs '" + level.getName() + "'");
        if (!mockedCallActivities.isEmpty()) {
            DeploymentBuilder deployment = processEngine.getRepositoryService().createDeployment();
            for (BpmnModelInstance mockedCallActivity : mockedCallActivities) {
                String processDefinitionKey = mockedCallActivity
                        .getDefinitions()
                        .getChildElementsByType(Process.class)
                        .iterator()
                        .next()
                        .getId();
                boolean exists = !processEngine
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionKey(processDefinitionKey)
                        .list()
                        .isEmpty();
                if (exists)
                    throw new AssertionError("Process '" + processDefinitionKey + "' declared to be mocked, "
                            + "but it is already deployed. Please remove from your list of explicit deployments.");
                deployment.addModelInstance(processDefinitionKey + ".bpmn", mockedCallActivity);
            }
            deploymentId = deployment.deploy().getId();
        }
    }

    protected void init(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    protected void cleanup() {
        if (deploymentId != null) {
            processEngine.getRepositoryService().deleteDeployment(deploymentId, true);
        }
    }

    public StartableRunner toBeStartedBy() {
        return (StartableRunner) runners.get(runners.size() - 1);
    }
}
