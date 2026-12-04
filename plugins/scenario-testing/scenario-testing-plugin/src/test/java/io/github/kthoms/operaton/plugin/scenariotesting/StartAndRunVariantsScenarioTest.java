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

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Start variants (fromAfter, custom starter, business key), several runs in one scenario, and failure paths. */
class StartAndRunVariantsScenarioTest extends ScenarioFixtures {

    private static BpmnModelInstance twoTasks(String key) {
        return Bpmn.createExecutableProcess(key)
                .startEvent("start")
                .userTask("first")
                .userTask("second")
                .endEvent("end")
                .done();
    }

    @Test
    void startingFromAfterAnActivitySkipsThatActivityAndEverythingBeforeIt() {
        deploy(twoTasks("two-tasks"));
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("second")).thenReturn(task -> task.complete());

        Scenario run = Scenario.run(scenario)
                .startByKey("two-tasks")
                .fromAfter("first")
                .execute();

        verify(scenario, never()).hasStarted("first");
        verify(scenario, never()).hasStarted("start");
        verify(scenario).hasCompleted("second");
        verify(scenario).hasCompleted("end");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void customProcessStarterDeliversTheInstanceThatIsDriven() {
        deploy(twoTasks("custom-start"));
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("first")).thenReturn(task -> task.complete());
        when(scenario.waitsAtUserTask("second")).thenReturn(task -> task.complete());
        AtomicReference<ProcessInstance> started = new AtomicReference<>();

        Scenario run = Scenario.run(scenario)
                .startBy(() -> {
                    ProcessInstance instance = processEngine()
                            .getRuntimeService()
                            .startProcessInstanceByKey("custom-start", "custom-bk", Map.of("origin", "starter"));
                    started.set(instance);
                    return instance;
                })
                .execute();

        assertThat(run.instance(scenario).getId()).isEqualTo(started.get().getId());
        assertThat(run.instance(scenario).getBusinessKey()).isEqualTo("custom-bk");
        verify(scenario).hasCompleted("first");
        verify(scenario).hasCompleted("second");
        assertThat(isEnded(started.get().getId())).isTrue();
    }

    @Test
    void failingCustomStarterPropagatesItsExceptionAndStartsNoInstance() {
        deploy(twoTasks("never-started"));
        ProcessScenario scenario = mock(ProcessScenario.class);

        assertThatThrownBy(() -> Scenario.run(scenario)
                        .startBy(() -> {
                            throw new IllegalStateException("starter broke");
                        })
                        .execute())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("starter broke");

        assertThat(processEngine()
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
        assertClockIsReal();
    }

    @Test
    void startingByKeyWithABusinessKeyOnlySetsItWithoutVariables() {
        deploy(twoTasks("keyed"));
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("first")).thenReturn(task -> task.complete());
        when(scenario.waitsAtUserTask("second")).thenReturn(task -> task.complete());

        Scenario run = Scenario.run(scenario).startByKey("keyed", "bk-42").execute();

        assertThat(run.instance(scenario).getBusinessKey()).isEqualTo("bk-42");
        assertThat(processEngine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(run.instance(scenario).getId())
                        .count())
                .isZero();
    }

    @Test
    void oneRunDrivesTwoScenariosOnTwoDifferentInstancesIndependently() {
        deploy(twoTasks("alpha"), twoTasks("beta"));
        ProcessScenario alpha = mock(ProcessScenario.class);
        ProcessScenario beta = mock(ProcessScenario.class);
        when(alpha.waitsAtUserTask("first")).thenReturn(task -> task.complete());
        when(alpha.waitsAtUserTask("second")).thenReturn(task -> task.complete());
        when(beta.waitsAtUserTask("second")).thenReturn(task -> task.complete(Map.of("only", "beta")));

        Scenario run = Scenario.run(alpha)
                .startByKey("alpha", "a-1")
                .run(beta)
                .startByKey("beta")
                .fromBefore("second")
                .execute();

        ProcessInstance a = run.instance(alpha);
        ProcessInstance b = run.instance(beta);
        assertThat(a.getId()).isNotEqualTo(b.getId());
        assertThat(a.getBusinessKey()).isEqualTo("a-1");
        verify(alpha).hasCompleted("first");
        verify(alpha).hasCompleted("second");
        verify(beta, never()).hasStarted("first");
        verify(beta).hasCompleted("second");
        assertThat(isEnded(a.getId())).isTrue();
        assertThat(isEnded(b.getId())).isTrue();
        assertThat(run.instances(alpha)).hasSize(1);
        assertThat(run.instances(beta)).hasSize(1);
    }

    @Test
    void receiveTaskMessageVariablesLandOnTheInstance() {
        deploy(Bpmn.createExecutableProcess("awaiting")
                .startEvent()
                .receiveTask("payment")
                .message("paid-msg")
                .endEvent()
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtReceiveTask("payment")).thenReturn(message -> message.receive(Map.of("amount", 7)));

        Scenario run = Scenario.run(scenario).startByKey("awaiting").execute();

        assertThat(processEngine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(run.instance(scenario).getId())
                        .variableName("amount")
                        .singleResult()
                        .getValue())
                .isEqualTo(7);
    }

    @Test
    void userTaskEscalationBranchIsTakenWhenTheActionEscalates() {
        deploy(Bpmn.createExecutableProcess("escalatable")
                .startEvent()
                .userTask("check")
                .endEvent("normal")
                .moveToActivity("check")
                .boundaryEvent("escalated")
                .escalation("ESC-1")
                .endEvent("escalatedEnd")
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("check")).thenReturn(task -> task.handleEscalation("ESC-1"));

        Scenario run = Scenario.run(scenario).startByKey("escalatable").execute();

        verify(scenario).hasCompleted("escalatedEnd");
        verify(scenario, never()).hasStarted("normal");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void unknownProcessDefinitionKeyFailsLoudly() {
        ProcessScenario scenario = mock(ProcessScenario.class);

        assertThatThrownBy(() ->
                        Scenario.run(scenario).startByKey("does-not-exist").execute())
                .hasMessageContaining("does-not-exist");
        assertClockIsReal();
    }

    @Test
    void clockIsResetWhenAnActionThrowsAfterTheSimulatedClockWasAdvanced() {
        deploy(twoTasks("throwing"));
        ProcessScenario scenario = mock(ProcessScenario.class);
        AtomicReference<Long> clockInsideAction = new AtomicReference<>();
        when(scenario.waitsAtUserTask("first"))
                .thenReturn(task -> task.defer("PT2H", () -> {
                    clockInsideAction.set(ClockUtil.getCurrentTime().getTime());
                    throw new IllegalStateException("action blew up");
                }));

        assertThatThrownBy(() -> Scenario.run(scenario).startByKey("throwing").execute())
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("action blew up");

        // the clock really was advanced when the action ran ...
        assertThat(clockInsideAction.get()).isGreaterThan(System.currentTimeMillis() + 90 * 60_000L);
        // ... and is back at the real time afterwards
        assertClockIsReal();
    }

    @Test
    void clockIsResetWhenAWaitStateHasNoAction() {
        deploy(twoTasks("unattended"));
        ProcessScenario scenario = mock(ProcessScenario.class);

        assertThatThrownBy(() -> Scenario.run(scenario).startByKey("unattended").execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("waits at an unexpected UserTask 'first'");

        verify(scenario, never()).hasCompleted("first");
        assertClockIsReal();
    }

    private static void assertClockIsReal() {
        assertThat(ClockUtil.getCurrentTime().getTime()).isCloseTo(System.currentTimeMillis(), Offset.offset(60_000L));
    }
}
