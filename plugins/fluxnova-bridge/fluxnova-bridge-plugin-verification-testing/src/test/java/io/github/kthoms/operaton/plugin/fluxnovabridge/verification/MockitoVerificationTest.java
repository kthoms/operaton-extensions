/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;

import org.finos.fluxnova.bpm.engine.delegate.BpmnError;
import org.finos.fluxnova.bpm.test.mockito.FluxnovaMockito;
import org.finos.fluxnova.bpm.test.mockito.mock.FluentJavaDelegateMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.exceptions.verification.WantedButNotInvoked;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;

/**
 * The released {@code fluxnova-bpm-testing-mockito:2.0.0} ({@code FluxnovaMockito}) on an Operaton engine: mocks
 * registered in the bridge's {@code Mocks} registry and called from {@code camunda:delegateExpression}s of real
 * processes, verified through the foreign {@code MockitoVerification}, backed by real Mockito.
 */
class MockitoVerificationTest {

    private ProcessEngine engine;

    @BeforeEach
    void startEngine() {
        engine = TestingEngines.startWithMocks("mockito");
        TestingEngines.deploy(engine, "worker.bpmn", TestingEngines.bpmn("""
                <process id="worker" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:delegateExpression="${worker}"/>
                  <boundaryEvent id="boundary" attachedToRef="work">
                    <errorEventDefinition errorRef="rejected"/>
                  </boundaryEvent>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <sequenceFlow id="f3" sourceRef="boundary" targetRef="rejectedTask"/>
                  <userTask id="wait"/>
                  <userTask id="rejectedTask"/>
                </process>
                """));
    }

    @AfterEach
    void closeEngine() {
        FluxnovaMockito.reset();
        engine.close();
    }

    @Test
    void registeredDelegateMockIsCalled() {
        FluxnovaMockito.registerJavaDelegateMock("worker");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("worker", "bk-7");

        ArgumentCaptor<org.finos.fluxnova.bpm.engine.delegate.DelegateExecution> executed =
                FluxnovaMockito.verifyJavaDelegateMock("worker").executed();
        assertThat(executed.getAllValues()).hasSize(1);
        org.finos.fluxnova.bpm.engine.delegate.DelegateExecution execution = executed.getValue();
        assertThat(execution.getProcessInstanceId()).isEqualTo(instance.getId());
        assertThat(execution.getProcessBusinessKey()).isEqualTo("bk-7");
        // the mock let the process go on: it waits in the user task behind the service task
        assertThat(engine.getTaskService().createTaskQuery().singleResult().getTaskDefinitionKey())
                .isEqualTo("wait");
    }

    @Test
    void mockedDelegateInRealProcessOnEmbeddedEngine() {
        FluentJavaDelegateMock worker = FluxnovaMockito.registerJavaDelegateMock("worker");

        // default mock does nothing: the process waits in the user task behind the service task
        ProcessInstance passthrough = engine.getRuntimeService().startProcessInstanceByKey("worker");
        assertThat(taskKeys(passthrough)).containsExactly("wait");
        FluxnovaMockito.verifyJavaDelegateMock("worker").executed();

        // the mock now rejects: the BpmnError reaches the boundary event of the real process
        worker.onExecutionThrowBpmnError(new BpmnError("rejected"));
        ProcessInstance rejected = engine.getRuntimeService().startProcessInstanceByKey("worker");
        assertThat(taskKeys(rejected)).containsExactly("rejectedTask");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isEqualTo(2);

        // both starts called the delegate
        FluxnovaMockito.verifyJavaDelegateMock("worker").executed(times(2));
    }

    @Test
    void unmetMockVerificationFailsTheTest() {
        FluxnovaMockito.registerJavaDelegateMock("worker");

        // the delegate was never invoked: Mockito's WantedButNotInvoked propagates out of the foreign verify call
        assertThatThrownBy(
                        () -> FluxnovaMockito.verifyJavaDelegateMock("worker").executed())
                .isInstanceOf(WantedButNotInvoked.class)
                .hasMessageContaining("Wanted but not invoked");

        // once the process ran it, the same verification passes
        engine.getRuntimeService().startProcessInstanceByKey("worker");
        FluxnovaMockito.verifyJavaDelegateMock("worker").executed();
    }

    private java.util.List<String> taskKeys(ProcessInstance instance) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance.getId()).list().stream()
                .map(Task::getTaskDefinitionKey)
                .toList();
    }
}
