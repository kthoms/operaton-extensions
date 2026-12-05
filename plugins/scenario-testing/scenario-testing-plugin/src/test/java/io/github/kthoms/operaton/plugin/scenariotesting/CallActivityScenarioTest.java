/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Call activities: a sub-scenario for the called process, or a mocked call activity. */
class CallActivityScenarioTest extends ScenarioFixtures {

    private static BpmnModelInstance parent() {
        return Bpmn.createExecutableProcess("parent")
                .startEvent()
                .callActivity("creditCheck")
                .calledElement("credit-check")
                .endEvent("parentEnd")
                .done();
    }

    private static BpmnModelInstance child() {
        return Bpmn.createExecutableProcess("credit-check")
                .startEvent()
                .userTask("assess")
                .endEvent("childEnd")
                .done();
    }

    @Test
    void calledProcessIsRunByItsOwnScenario() {
        deploy(parent(), child());
        ProcessScenario parentScenario = mock(ProcessScenario.class);
        ProcessScenario childScenario = mock(ProcessScenario.class);
        when(parentScenario.runsCallActivity("creditCheck")).thenReturn(Scenario.use(childScenario));
        when(childScenario.waitsAtUserTask("assess")).thenReturn(task -> task.complete(Map.of("score", 710)));

        Scenario run = Scenario.run(parentScenario).startByKey("parent").execute();

        verify(childScenario).hasCompleted("assess");
        verify(childScenario).hasCompleted("childEnd");
        verify(parentScenario).hasCompleted("creditCheck");
        verify(parentScenario).hasCompleted("parentEnd");
        assertThat(run.instances(childScenario)).hasSize(1);
        assertThat(isEnded(run.instance(parentScenario).getId())).isTrue();
        assertThat(processEngine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(run.instance(childScenario).getId())
                        .variableName("score")
                        .singleResult()
                        .getValue())
                .isEqualTo(710);
    }

    @Test
    void callActivityWithoutScenarioFailsNamingTheActivity() {
        deploy(parent(), child());
        ProcessScenario parentScenario = mock(ProcessScenario.class);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> Scenario.run(parentScenario).startByKey("parent").execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageMatching(
                        "Process Instance \\{parent:\\d+:[^,]+, [^}]+\\} waits at an unexpected CallActivity 'creditCheck'\\.");
    }

    @Test
    void mockedCallActivityIsCompletedByTheScenarioWithoutTheCalledProcess() {
        deploy(parent());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtMockedCallActivity("creditCheck")).thenReturn(call -> call.complete(Map.of("score", 640)));

        Scenario run = Scenario.run(scenario)
                .withMockedProcess("credit-check")
                .startByKey("parent")
                .execute();

        verify(scenario).hasCompleted("parentEnd");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
        // the mocked process was deployed for the run only
        assertThat(processEngine()
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionKey("credit-check")
                        .count())
                .isZero();
    }

    @Test
    void mockingAProcessThatIsAlreadyDeployedFails() {
        deploy(parent(), child());
        ProcessScenario scenario = mock(ProcessScenario.class);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Scenario.run(scenario)
                        .withMockedProcess("credit-check")
                        .startByKey("parent")
                        .execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Process 'credit-check' declared to be mocked, but it is already deployed");
    }
}
