/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.SignalEventDefinition;

/** Jobs the runner must drive, and the failures it must raise instead of passing silently. */
class RunnerGuardsScenarioTest extends ScenarioFixtures {

    /** A user task whose timeout task listener sets the variable timedOut after one hour. */
    private static BpmnModelInstance taskWithTimeoutListener() {
        return Bpmn.createExecutableProcess("timeout-listener")
                .startEvent()
                .userTask("work")
                .operatonTaskListenerExpressionTimeoutWithDuration(
                        "slow", "${task.setVariable('timedOut', true)}", "PT1H")
                .endEvent("done")
                .done();
    }

    /** One branch waits for the signal, the other throws it; the signal is delivered by an event job. */
    private static BpmnModelInstance asyncSignal() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("async-signal")
                .startEvent()
                .parallelGateway("fork")
                .intermediateCatchEvent("catcher")
                .signal("ping")
                .endEvent("received")
                .moveToNode("fork")
                .intermediateThrowEvent("thrower")
                .signal("ping")
                .endEvent("thrown")
                .done();
        for (SignalEventDefinition definition : model.getModelElementsByType(SignalEventDefinition.class)) {
            definition.setOperatonAsync(true);
        }
        return model;
    }

    private static BpmnModelInstance conditional() {
        return Bpmn.createExecutableProcess("conditional")
                .startEvent()
                .intermediateCatchEvent("untilApproved")
                .conditionalEventDefinition()
                .condition("${approved}")
                .conditionalEventDefinitionDone()
                .endEvent("done")
                .done();
    }

    @Test
    void timeoutTaskListenerJobFiresOnTheSimulatedClockBeforeALaterDeferredAction() {
        deploy(taskWithTimeoutListener());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("work")).thenReturn(task -> task.defer("PT2H", task::complete));

        Scenario run = Scenario.run(scenario).startByKey("timeout-listener").execute();

        verify(scenario).hasCompleted("done");
        HistoricVariableInstance timedOut = processEngine()
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(run.instance(scenario).getId())
                .variableName("timedOut")
                .singleResult();
        assertThat(timedOut).isNotNull();
        assertThat(timedOut.getValue()).isEqualTo(true);
    }

    @Test
    void asynchronousSignalDeliveredByAnEventJobIsDriven() {
        deploy(asyncSignal());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtSignalIntermediateCatchEvent("catcher")).thenReturn(signal -> {});

        Scenario run = Scenario.run(scenario).startByKey("async-signal").execute();

        verify(scenario).hasCompleted("received");
        verify(scenario).hasCompleted("thrown");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void conditionalEventWithoutActionFailsTheRun() {
        deploy(conditional());
        ProcessScenario scenario = mock(ProcessScenario.class);

        assertThatThrownBy(
                        () -> Scenario.run(scenario).startByKey("conditional").execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageMatching(
                        "conditional waits at an unexpected ConditionalIntermediateEvent 'untilApproved'\\.");
        verify(scenario, never()).hasCompleted("done");
    }

    @Test
    void conditionalEventActionThatThrowsKeepsItsRuntimeExceptionType() {
        deploy(conditional());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtConditionalIntermediateEvent("untilApproved")).thenReturn(instance -> {
            throw new ProcessEngineException("condition action failed");
        });

        assertThatThrownBy(
                        () -> Scenario.run(scenario).startByKey("conditional").execute())
                .isExactlyInstanceOf(ProcessEngineException.class)
                .hasMessage("condition action failed");
    }

    @Test
    void deferredActionThatThrowsKeepsItsRuntimeExceptionType() {
        deploy(Bpmn.createExecutableProcess("deferred-failure")
                .startEvent()
                .userTask("work")
                .endEvent()
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("work"))
                .thenReturn(task -> task.defer("PT5M", () -> {
                    throw new ProcessEngineException("deferred action failed");
                }));

        assertThatThrownBy(() ->
                        Scenario.run(scenario).startByKey("deferred-failure").execute())
                .isExactlyInstanceOf(ProcessEngineException.class)
                .hasMessage("deferred action failed");
    }

    @Test
    void instanceOfAScenarioThatDidNotRunAProcessFailsInsteadOfReturningNull() {
        deploy(conditional());
        ProcessScenario ran = mock(ProcessScenario.class);
        ProcessScenario other = mock(ProcessScenario.class);
        when(ran.waitsAtConditionalIntermediateEvent("untilApproved"))
                .thenReturn(instance ->
                        processEngine().getRuntimeService().setVariable(instance.getId(), "approved", true));

        Scenario run = Scenario.run(ran).startByKey("conditional").execute();

        assertThat(run.instance(ran)).isNotNull();
        assertThatThrownBy(() -> run.instance(other))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Scenario did not run a process instance for the scenario provided as a parameter");
    }

    @Test
    void runOnAnEngineWithHistoryLevelNoneFailsInsteadOfPassingWithoutDrivingAnything() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("history-none");
        configuration.setJdbcUrl("jdbc:h2:mem:history-none;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("none");
        ProcessEngine noHistory = configuration.buildProcessEngine();
        try {
            noHistory
                    .getRepositoryService()
                    .createDeployment()
                    .addModelInstance("conditional.bpmn", conditional())
                    .deploy();
            ProcessScenario scenario = mock(ProcessScenario.class);

            assertThatThrownBy(() -> Scenario.run(scenario)
                            .startByKey("conditional")
                            .engine(noHistory)
                            .execute())
                    .isExactlyInstanceOf(IllegalStateException.class)
                    .hasMessage("Scenario runs need history level 'activity' or higher, the engine runs 'none'");
            verify(scenario, never()).waitsAtConditionalIntermediateEvent("untilApproved");
        } finally {
            noHistory.close();
        }
    }
}
