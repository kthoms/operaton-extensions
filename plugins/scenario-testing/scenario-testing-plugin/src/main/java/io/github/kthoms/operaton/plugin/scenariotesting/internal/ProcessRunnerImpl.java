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
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.IdComparator;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Log;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.waitstate.CallActivityExecutable;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner.ExecutableRunner.StartingByKey;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner.ExecutableRunner.StartingByMessage;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner.ExecutableRunner.StartingByStarter;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessRunner.StartableRunner;
import io.github.kthoms.operaton.plugin.scenariotesting.run.ProcessStarter;
import java.util.*;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * @author Martin Schimak
 */
public class ProcessRunnerImpl extends AbstractRunner
        implements StartingByKey, StartingByMessage, StartableRunner, StartingByStarter, ProcessRunner {

    private final Map<String, Boolean> fromActivityIds = new HashMap<>();
    private final Set<String> executed = new HashSet<>();
    private final Set<String> started = new HashSet<>();
    private final Set<String> finished = new HashSet<>();

    ScenarioImpl scenarioExecutor;
    ProcessScenario scenario;
    ProcessInstance processInstance;
    String processDefinitionKey;
    String businessKey;

    private String startMessage;
    private ProcessStarter processStarter;
    private Map<String, Object> variables;

    public ProcessRunnerImpl(ScenarioImpl scenarioExecutor, ProcessScenario scenario) {
        this.scenarioExecutor = scenarioExecutor;
        this.scenario = scenario;
    }

    @Override
    public StartingByStarter startBy(ProcessStarter scenarioStarter) {
        this.processStarter = scenarioStarter;
        return this;
    }

    @Override
    public StartingByKey startByKey(String processDefinitionKey) {
        this.processDefinitionKey = processDefinitionKey;
        return this;
    }

    @Override
    public StartingByKey startByKey(String processDefinitionKey, Map<String, Object> variables) {
        this.processDefinitionKey = processDefinitionKey;
        this.variables = variables;
        return this;
    }

    @Override
    public StartingByKey startByKey(String processDefinitionKey, String businessKey, Map<String, Object> variables) {
        this.processDefinitionKey = processDefinitionKey;
        this.variables = variables;
        this.businessKey = businessKey;
        return this;
    }

    @Override
    public StartingByKey startByKey(String processDefinitionKey, String businessKey) {
        return startByKey(processDefinitionKey, businessKey, null);
    }

    @Override
    public StartingByMessage startByMessage(String messageName) {
        this.startMessage = messageName;
        return this;
    }

    @Override
    public StartingByMessage startByMessage(String messageName, Map<String, Object> variables) {
        this.startMessage = messageName;
        this.variables = variables;
        return this;
    }

    @Override
    public StartingByKey fromBefore(String activityId) {
        fromActivityIds.put(activityId, true);
        return this;
    }

    @Override
    public StartingByKey fromAfter(String activityId) {
        fromActivityIds.put(activityId, false);
        return this;
    }

    @Override
    public StartableRunner run(ProcessScenario scenario) {
        scenarioExecutor.runners.add(new ProcessRunnerImpl(scenarioExecutor, scenario));
        return scenarioExecutor.toBeStartedBy();
    }

    @Override
    public ExecutableRunner engine(ProcessEngine processEngine) {
        scenarioExecutor.init(processEngine);
        return this;
    }

    @Override
    public StartableRunner withMockedProcess(String processDefinitionKey) {
        BpmnModelInstance mockedCallActivity = Bpmn.createProcess(processDefinitionKey)
                .executable()
                .startEvent()
                .userTask()
                .endEvent()
                .done();
        scenarioExecutor.mockedCallActivities.add(mockedCallActivity);
        return this;
    }

    @Override
    public Scenario execute() {
        return scenarioExecutor.execute();
    }

    public ProcessEngine engine() {
        return scenarioExecutor.processEngine;
    }

    public String getProcessDefinitionKey() {
        return processDefinitionKey;
    }

    public void running(CallActivityExecutable executable) {
        this.scenarioExecutor = executable.runner.scenarioExecutor;
        this.scenarioExecutor.runners.add(this);
        this.processInstance = executable;
        processDefinitionKey = engine().getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionId(processInstance.getProcessDefinitionId())
                .singleResult()
                .getKey();
        setExecuted();
    }

    public ProcessInstance run() {
        if (this.processInstance == null) {
            if (this.processDefinitionKey != null) {
                this.processStarter = new ProcessStarter() {
                    @Override
                    public ProcessInstance start() {
                        if (fromActivityIds.isEmpty()) {
                            return scenarioExecutor
                                    .processEngine
                                    .getRuntimeService()
                                    .startProcessInstanceByKey(processDefinitionKey, businessKey, variables);
                        } else {
                            ProcessInstantiationBuilder builder = scenarioExecutor
                                    .processEngine
                                    .getRuntimeService()
                                    .createProcessInstanceByKey(processDefinitionKey);
                            for (String activityId : fromActivityIds.keySet()) {
                                Boolean from = fromActivityIds.get(activityId);
                                if (from) {
                                    builder.startBeforeActivity(activityId);
                                } else {
                                    builder.startAfterActivity(activityId);
                                }
                            }
                            if (variables != null) {
                                builder.setVariables(variables);
                            }
                            return builder.execute();
                        }
                    }
                };
            } else if (this.startMessage != null) {
                this.processStarter = new ProcessStarter() {
                    @Override
                    public ProcessInstance start() {
                        return scenarioExecutor
                                .processEngine
                                .getRuntimeService()
                                .startProcessInstanceByMessage(startMessage, variables);
                    }
                };
            }
        }
        if (processInstance == null) {
            this.processInstance = processStarter.start();
            if (processDefinitionKey == null) {
                processDefinitionKey = engine().getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionId(processInstance.getProcessDefinitionId())
                        .singleResult()
                        .getKey();
            }
            setExecuted();
        }
        return this.processInstance;
    }

    @Override
    public List<Executable> next() {
        run();
        List<Executable> executables = new ArrayList<>();
        executables.addAll(Executable.Deferreds.next(this));
        executables.addAll(Executable.Waitstates.next(this));
        executables.addAll(Executable.Jobs.next(this));
        if (executables.isEmpty()) setExecuted();
        return Executable.Helpers.first(executables);
    }

    public void setExecuted() {
        List<HistoricActivityInstance> instances = scenarioExecutor
                .processEngine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstance.getId())
                .list();
        Collections.sort(instances, new Comparator<HistoricActivityInstance>() {
            final IdComparator idComparator = new IdComparator();

            @Override
            public int compare(HistoricActivityInstance instance1, HistoricActivityInstance instance2) {
                return idComparator.compare(instance1.getId(), instance2.getId());
            }
        });
        for (HistoricActivityInstance instance : instances) {
            if (!started.contains(instance.getId())) {
                Log.Action.Started.log(
                        instance.getActivityType(),
                        instance.getActivityName(),
                        instance.getActivityId(),
                        processDefinitionKey,
                        instance.getProcessInstanceId(),
                        null,
                        null);
                scenario.hasStarted(instance.getActivityId());
                started.add(instance.getId());
            }
            if (instance.getEndTime() != null && !finished.contains(instance.getId())) {
                scenario.hasFinished(instance.getActivityId());
                if (instance.isCanceled()) {
                    Log.Action.Canceled.log(
                            instance.getActivityType(),
                            instance.getActivityName(),
                            instance.getActivityId(),
                            processDefinitionKey,
                            instance.getProcessInstanceId(),
                            null,
                            null);
                    scenario.hasCanceled(instance.getActivityId());
                } else {
                    Log.Action.Completed.log(
                            instance.getActivityType(),
                            instance.getActivityName(),
                            instance.getActivityId(),
                            processDefinitionKey,
                            instance.getProcessInstanceId(),
                            null,
                            null);
                    scenario.hasCompleted(instance.getActivityId());
                }
                finished.add(instance.getId());
            }
        }
    }

    public void setExecuted(WaitstateExecutable<?> executable) {
        executed.add(executable.historicDelegate.getId());
        setExecuted();
    }

    public boolean isExecuted(HistoricActivityInstance instance) {
        return executed.contains(instance.getId());
    }
}
