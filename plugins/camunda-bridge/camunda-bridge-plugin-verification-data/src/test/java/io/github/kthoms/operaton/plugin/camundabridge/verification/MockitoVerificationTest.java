/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;

import io.holunda.camunda.bpm.data.CamundaBpmData;
import io.holunda.camunda.bpm.data.factory.VariableFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.engine.delegate.BpmnError;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.engine.impl.cmmn.execution.CaseExecutionState;
import org.camunda.bpm.engine.test.mock.Mocks;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.TypedValue;
import org.camunda.community.mockito.CamundaMockito;
import org.camunda.community.mockito.cases.CaseExecutionEntityFake;
import org.camunda.community.mockito.delegate.DelegateExecutionFake;
import org.camunda.community.mockito.mock.FluentJavaDelegateMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.exceptions.verification.WantedButNotInvoked;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.mock.MockExpressionManager;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;

/**
 * The released Camunda 7 mockito extension (camunda-platform-7-mockito) on an Operaton engine: mocks registered in
 * {@code Mocks} and called from {@code delegateExpression}s of real processes, and the fakes that need no engine.
 */
class MockitoVerificationTest {

    private ProcessEngine engine;

    @BeforeEach
    void startEngine() {
        // the extension's README: the engine resolves ${name} through the mock registry (MockExpressionManager)
        engine = DataEngines.start("mockito", null, new MockExpressionManager());
        DataEngines.deploy(engine, "worker.bpmn", DataEngines.bpmn("""
                <process id="worker" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:delegateExpression="${worker}"/>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <userTask id="wait"/>
                </process>
                """));
    }

    @AfterEach
    void closeEngine() {
        CamundaMockito.reset();
        engine.close();
    }

    @Test
    void registeredDelegateMockIsCalled() {
        CamundaMockito.registerJavaDelegateMock("worker");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("worker", "bk-7");

        ArgumentCaptor<DelegateExecution> executed =
                CamundaMockito.verifyJavaDelegateMock("worker").executed();
        assertThat(executed.getAllValues()).hasSize(1);
        DelegateExecution execution = executed.getValue();
        assertThat(execution.getProcessInstanceId()).isEqualTo(instance.getId());
        assertThat(execution.getProcessBusinessKey()).isEqualTo("bk-7");
        // the mock let the process go on: it waits in the user task behind the service task
        assertThat(engine.getTaskService().createTaskQuery().singleResult().getTaskDefinitionKey())
                .isEqualTo("wait");
    }

    @Test
    void fluentJavaDelegateMockSetsVariables() {
        FluentJavaDelegateMock worker = CamundaMockito.registerJavaDelegateMock("worker");
        worker.onExecutionSetVariables(
                Variables.createVariables().putValue("result", 42).putValue("label", "done"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("worker");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "result"))
                .isEqualTo(42);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "label"))
                .isEqualTo("done");
        assertThat(engine.getRuntimeService().getVariables(instance.getId())).hasSize(2);
    }

    @Test
    void mockedDelegateInRealProcessOnEmbeddedEngine() {
        // autoMock reads the process file and registers a mock for every delegate expression in it
        CamundaMockito.autoMock("mockito/auto-mocked.bpmn");
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("mockito/auto-mocked.bpmn")
                .deploy();

        // default mocks do nothing: the check passes and the audit listener runs
        ProcessInstance approved = engine.getRuntimeService().startProcessInstanceByKey("autoMocked");
        assertThat(taskKeys(approved)).containsExactly("approved");
        CamundaMockito.verifyJavaDelegateMock("checkDelegate").executed();
        CamundaMockito.verifyExecutionListenerMock("auditListener").executed();

        // the check now rejects: the BpmnError reaches the boundary event of the real process
        CamundaMockito.getJavaDelegateMock("checkDelegate").onExecutionThrowBpmnError(new BpmnError("rejected"));
        ProcessInstance rejected = engine.getRuntimeService().startProcessInstanceByKey("autoMocked");
        assertThat(taskKeys(rejected)).containsExactly("rejectedTask");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(2);
        // both starts called the delegate, and the end listener of the service task ran both times: the interrupting
        // boundary event ends the activity the way the engine ends any activity
        CamundaMockito.verifyJavaDelegateMock("checkDelegate").executed(times(2));
        CamundaMockito.verifyExecutionListenerMock("auditListener").executed(times(2));
    }

    @Test
    void delegateExecutionFakeHoldsVariables() {
        VariableFactory<String> orderId = CamundaBpmData.stringVariable("orderId");
        DelegateExecutionFake execution = DelegateExecutionFake.of()
                .withId("execution-1")
                .withProcessInstanceId("pi-1")
                .withProcessBusinessKey("bk-1")
                .withVariable("amount", 42)
                .withVariableLocal("step", "pack")
                .withVariable(orderId, "A-1");

        assertThat(execution.getId()).isEqualTo("execution-1");
        assertThat(execution.getProcessInstanceId()).isEqualTo("pi-1");
        assertThat(execution.getProcessBusinessKey()).isEqualTo("bk-1");
        assertThat(execution.getVariable("amount")).isEqualTo(42);
        assertThat(execution.getVariableLocal("step")).isEqualTo("pack");
        assertThat(execution.getVariableNames()).containsExactlyInAnyOrder("amount", "step", "orderId");
        assertThat(execution.hasVariable("orderId")).isTrue();
        assertThat(execution.hasVariable("missing")).isFalse();
        assertThat(execution.getVariable("missing")).isNull();
        // a value set untyped stays untyped; a typed one keeps its type
        assertThat(execution.<TypedValue>getVariableTyped("amount").getValue()).isEqualTo(42);
        execution.setVariable("typed", Variables.stringValue("x"));
        assertThat(execution.<TypedValue>getVariableTyped("typed").getType().getName())
                .isEqualTo("string");
        execution.removeVariable("typed");
        assertThat(execution.getVariables())
                .containsOnly(Map.entry("amount", 42), Map.entry("step", "pack"), Map.entry("orderId", "A-1"));

        // bpm-data factories read and write the fake the way they do a live execution
        assertThat(orderId.from(execution).get()).isEqualTo("A-1");
        orderId.on(execution).set("B-2");
        assertThat(execution.getVariable("orderId")).isEqualTo("B-2");

        execution.setVariable("amount", 43);
        execution.removeVariable("step");
        assertThat(execution.getVariable("amount")).isEqualTo(43);
        assertThat(execution.hasVariableLocal("step")).isFalse();
        assertThat(execution.getVariableNames()).containsExactlyInAnyOrder("amount", "orderId");
        assertThatThrownBy(() -> orderId.on(execution).update(null))
                .as("a null function is rejected, not applied")
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void caseExecutionFakeCarriesItsState() {
        CaseExecutionEntityFake task = new CaseExecutionEntityFake("PI_review");

        task.setState(CaseExecutionState.ACTIVE);
        assertThat(task.getCurrentState()).isSameAs(CaseExecutionState.ACTIVE);
        assertThat(task.getCurrentState().getStateCode())
                .isEqualTo(org.operaton.bpm.engine.impl.cmmn.execution.CaseExecutionState.ACTIVE.getStateCode());

        task.disable();
        assertThat(task.getCurrentState()).isSameAs(CaseExecutionState.DISABLED);
        task.reenable();
        assertThat(task.getCurrentState()).isSameAs(CaseExecutionState.ENABLED);
        task.disable();
        task.enable();
        assertThat(task.getCurrentState().getStateCode())
                .isEqualTo(org.operaton.bpm.engine.impl.cmmn.execution.CaseExecutionState.ENABLED.getStateCode());
        assertThat(task.toString()).matches("CaseExecutionEntityFake\\{id='\\d+', state='enabled'\\}");
    }

    @Test
    void facadesResolveToTheirOwnEngine() {
        ProcessEngine other = DataEngines.start("mockito-other", null, new MockExpressionManager());
        try {
            DataEngines.deploy(other, "worker.bpmn", DataEngines.bpmn("""
                    <process id="worker" isExecutable="true">
                      <startEvent id="start"/>
                      <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                      <serviceTask id="work" camunda:delegateExpression="${worker}"/>
                      <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                      <userTask id="wait"/>
                    </process>
                    """));
            // one delegate, registered once in the shared mock registry, called by both engines in turn: what it
            // counts through the services of its execution is what the engine that called it holds. The instance the
            // delegate runs for is not committed yet, so it counts the instances committed before it
            List<Long> committedInstancesSeen = new ArrayList<>();
            Mocks.register("worker", (JavaDelegate) execution -> committedInstancesSeen.add(execution
                    .getProcessEngineServices()
                    .getRuntimeService()
                    .createProcessInstanceQuery()
                    .count()));

            ProcessInstance onA1 = engine.getRuntimeService().startProcessInstanceByKey("worker");
            ProcessInstance onA2 = engine.getRuntimeService().startProcessInstanceByKey("worker");
            ProcessInstance onB = other.getRuntimeService().startProcessInstanceByKey("worker");

            // a's first start saw nothing, a's second saw a's first, b's start saw none of a's two
            assertThat(committedInstancesSeen).containsExactly(0L, 1L, 0L);

            // and the facades of each engine, taken from outside, see only their own instances
            org.camunda.bpm.engine.RuntimeService runtimeA =
                    DataEngines.foreign(engine).getRuntimeService();
            org.camunda.bpm.engine.RuntimeService runtimeB =
                    DataEngines.foreign(other).getRuntimeService();
            assertThat(runtimeA.createProcessInstanceQuery().list())
                    .extracting(org.camunda.bpm.engine.runtime.ProcessInstance::getId)
                    .containsExactlyInAnyOrder(onA1.getId(), onA2.getId());
            assertThat(runtimeB.createProcessInstanceQuery().list())
                    .extracting(org.camunda.bpm.engine.runtime.ProcessInstance::getId)
                    .containsExactly(onB.getId());
            // (ids come from each engine's own sequence and can repeat across engines: the lists above, not a lookup by
            // id, show that each facade sees its own engine only)
        } finally {
            other.close();
        }
    }

    @Test
    void unmetMockVerificationFailsTheTest() {
        CamundaMockito.registerJavaDelegateMock("worker");

        // the delegate was never invoked: Mockito's WantedButNotInvoked propagates out of the foreign verify call
        assertThatThrownBy(() -> CamundaMockito.verifyJavaDelegateMock("worker").executed())
                .isInstanceOf(WantedButNotInvoked.class)
                .hasMessageContaining("Wanted but not invoked");

        // once the process ran it, the same verification passes
        engine.getRuntimeService().startProcessInstanceByKey("worker");
        CamundaMockito.verifyJavaDelegateMock("worker").executed();
    }

    private List<String> taskKeys(ProcessInstance instance) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance.getId()).list().stream()
                .map(Task::getTaskDefinitionKey)
                .toList();
    }
}
