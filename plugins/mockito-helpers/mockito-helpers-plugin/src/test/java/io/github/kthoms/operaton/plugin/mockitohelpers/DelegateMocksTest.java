/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.getExecutionListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.getJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.registerExecutionListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.registerJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.registerTaskListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyExecutionListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyTaskListenerMock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;

import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentJavaDelegateMock;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** The fluent mocks of JavaDelegate, ExecutionListener and TaskListener, run by a real engine. */
@ExtendWith(MockitoHelpersExtension.class)
class DelegateMocksTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    RuntimeService runtimeService;
    TaskService taskService;
    HistoryService historyService;

    private void registerListenerMocks() {
        registerExecutionListenerMock("startListener");
        registerExecutionListenerMock("endListener");
        registerTaskListenerMock("reviewListener");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void javaDelegateMockSetsVariables() {
        registerListenerMocks();
        registerJavaDelegateMock("checkDelegate").onExecutionSetVariables(Map.of("score", 700, "checked", true));

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        assertThat(runtimeService.getVariable(instance.getId(), "score")).isEqualTo(700);
        assertThat(runtimeService.getVariable(instance.getId(), "checked")).isEqualTo(true);
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("review");
        ArgumentCaptor<DelegateExecution> captor =
                verifyJavaDelegateMock("checkDelegate").executed();
        assertThat(captor.getValue().getProcessInstanceId()).isEqualTo(instance.getId());
        assertThat(captor.getValue().getCurrentActivityId()).isEqualTo("check");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void javaDelegateMockSetsASingleVariable() {
        registerListenerMocks();
        registerJavaDelegateMock("checkDelegate").onExecutionSetVariable("score", 512);

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        assertThat(runtimeService.getVariable(instance.getId(), "score")).isEqualTo(512);
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void javaDelegateMockThrowsABpmnErrorThatTheProcessCatches() {
        registerListenerMocks();
        registerJavaDelegateMock("checkDelegate").onExecutionThrowBpmnError("CHECK_FAILED", "bureau unreachable");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("failed")
                        .count())
                .isEqualTo(1);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        verifyTaskListenerMock("reviewListener").executedNever();
        verifyJavaDelegateMock("checkDelegate").executed();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void javaDelegateMockThrowsAnExceptionThatFailsTheCommand() {
        registerListenerMocks();
        registerJavaDelegateMock("checkDelegate").onExecutionThrowException(new IllegalStateException("bureau down"));

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("delegate-flow"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bureau down");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void aNullVariableMapIsRefusedWhenTheMockIsDescribed() {
        FluentJavaDelegateMock step = registerJavaDelegateMock("stepDelegate");
        VariableMap valid = Variables.putValue("a", 1);
        Map<String, Object> plain = Map.of("a", 1);

        assertThatThrownBy(() -> step.onExecutionSetVariables((VariableMap) null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables must not be null");
        assertThatThrownBy(() -> step.onExecutionSetVariables((Map<String, Object>) null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables must not be null");
        assertThatThrownBy(() -> step.onExecutionSetVariables(valid, valid, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables[2] must not be null");
        assertThatThrownBy(() -> step.onExecutionSetVariables(plain, plain, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables[2] must not be null");
        assertThatThrownBy(() -> step.onExecutionSetVariables((VariableMap) null, valid))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables[0] must not be null");
    }

    @Test
    @Deployment(resources = "bpmn/loop-flow.bpmn")
    void consecutiveInvocationsSetConsecutiveVariablesAndTheLastOneRepeats() {
        FluentJavaDelegateMock step = registerJavaDelegateMock("stepDelegate");
        step.onExecutionSetVariables(Map.of("done", false, "round", 1), Map.of("done", true, "round", 2));

        ProcessInstance first = runtimeService.startProcessInstanceByKey("loop-flow");
        ProcessInstance second = runtimeService.startProcessInstanceByKey("loop-flow");

        // first instance: invocations 1 and 2 end it; second instance: invocation 3 repeats the last map
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(first.getId())
                        .variableName("round")
                        .singleResult()
                        .getValue())
                .isEqualTo(2);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(second.getId())
                        .variableName("round")
                        .singleResult()
                        .getValue())
                .isEqualTo(2);
        verifyJavaDelegateMock(step).executed(times(3));
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void executionListenerMocksSetVariablesAndAreVerifiable() {
        registerTaskListenerMock("reviewListener");
        registerJavaDelegateMock("checkDelegate");
        registerExecutionListenerMock("startListener").onExecutionSetVariable("started", true);
        registerExecutionListenerMock("endListener").onExecutionSetVariables(Map.of("ended", true));

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        assertThat(runtimeService.getVariable(instance.getId(), "started")).isEqualTo(true);
        assertThat(runtimeService.getVariable(instance.getId(), "ended")).isEqualTo(true);
        assertThat(verifyExecutionListenerMock("startListener")
                        .executed()
                        .getValue()
                        .getProcessInstanceId())
                .isEqualTo(instance.getId());
        assertThat(verifyExecutionListenerMock(getExecutionListenerMock("endListener"))
                        .executed()
                        .getValue()
                        .getProcessInstanceId())
                .isEqualTo(instance.getId());
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void executionListenerMockThrowsABpmnError() {
        registerTaskListenerMock("reviewListener");
        registerJavaDelegateMock("checkDelegate");
        registerExecutionListenerMock("endListener");
        registerExecutionListenerMock("startListener").onExecutionThrowBpmnError("CHECK_FAILED");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        // the error is thrown by the listener of the service task: its boundary event catches it
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("failed")
                        .count())
                .isEqualTo(1);
        verifyJavaDelegateMock("checkDelegate").executedNever();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void taskListenerMockSetsVariablesOnTheTask() {
        registerExecutionListenerMock("startListener");
        registerExecutionListenerMock("endListener");
        registerJavaDelegateMock("checkDelegate");
        registerTaskListenerMock("reviewListener").onExecutionSetVariable("reviewer", "alice");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(taskService.getVariable(task.getId(), "reviewer")).isEqualTo("alice");
        DelegateTask delegateTask =
                verifyTaskListenerMock("reviewListener").executed().getValue();
        assertThat(delegateTask.getId()).isEqualTo(task.getId());
        assertThat(delegateTask.getTaskDefinitionKey()).isEqualTo("review");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void taskListenerMockWrapsACheckedException() {
        registerExecutionListenerMock("startListener");
        registerExecutionListenerMock("endListener");
        registerJavaDelegateMock("checkDelegate");
        registerTaskListenerMock("reviewListener").onExecutionThrowException(new IOException("no assignee service"));

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("delegate-flow"))
                .hasRootCauseInstanceOf(IOException.class)
                .hasRootCauseMessage("no assignee service");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void anUnregisteredNameFailsTheProcessLoudly() {
        registerListenerMocks();

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("delegate-flow"))
                .hasMessageContaining("checkDelegate");
        assertThatThrownBy(() -> getJavaDelegateMock("checkDelegate"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no instance registered for name=checkDelegate");
    }
}
