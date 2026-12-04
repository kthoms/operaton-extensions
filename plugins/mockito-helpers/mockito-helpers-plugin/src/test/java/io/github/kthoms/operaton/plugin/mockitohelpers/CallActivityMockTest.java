/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static io.github.kthoms.operaton.plugin.mockitohelpers.ProcessExpressions.registerCallActivityMock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.mockitohelpers.process.CallActivityMock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Stub processes deployed in place of the process a call activity calls. */
@ExtendWith(MockitoHelpersExtension.class)
class CallActivityMockTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    RuntimeService runtimeService;
    TaskService taskService;
    HistoryService historyService;
    ManagementService managementService;
    RepositoryService repositoryService;

    private final List<String> deployments = new ArrayList<>();

    @AfterEach
    void removeDeployments() {
        deployments.forEach(id -> repositoryService.deleteDeployment(id, true));
    }

    private void deploy(CallActivityMock mock) {
        deployments.add(mock.deploy(engine.getProcessEngine()).getId());
    }

    private ProcessInstance startParent(Map<String, Object> variables) {
        deployments.add(repositoryService
                .createDeployment()
                .addClasspathResource("bpmn/call-parent.bpmn")
                .deploy()
                .getId());
        return runtimeService.startProcessInstanceByKey("call-parent", variables);
    }

    private String waitingTask(ProcessInstance instance) {
        return taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getTaskDefinitionKey();
    }

    private long endedActivities(ProcessInstance instance, String activityId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .finished()
                .count();
    }

    @Test
    void theStubSetsVariablesThatTheCallActivityMapsBack() {
        deploy(registerCallActivityMock("child")
                .onExecutionSetVariables(
                        Variables.createVariables().putValue("approved", true).putValue("limit", 5000)));

        ProcessInstance parent = startParent(Map.of());

        assertThat(waitingTask(parent)).isEqualTo("afterChild");
        assertThat(runtimeService.getVariable(parent.getId(), "approved")).isEqualTo(true);
        assertThat(runtimeService.getVariable(parent.getId(), "limit")).isEqualTo(5000);
    }

    @Test
    void settingVariablesKeepsTheVariablesTheCalledInstanceReceived() {
        AtomicReference<Object> seen = new AtomicReference<>();
        deploy(registerCallActivityMock("child")
                .onExecutionSetVariables(Variables.createVariables().putValue("set", 1))
                .onExecutionDo(execution -> seen.set(execution.getVariable("existing")))
                .onExecutionAddVariables(Variables.createVariables().putValue("added", 2))
                .onExecutionAddVariable("single", 3));

        ProcessInstance parent = startParent(Map.of("existing", "yes"));

        assertThat(seen.get()).isEqualTo("yes");
        assertThat(runtimeService.getVariable(parent.getId(), "existing")).isEqualTo("yes");
        assertThat(runtimeService.getVariable(parent.getId(), "set")).isEqualTo(1);
        assertThat(runtimeService.getVariable(parent.getId(), "added")).isEqualTo(2);
        assertThat(runtimeService.getVariable(parent.getId(), "single")).isEqualTo(3);
    }

    @Test
    void aNullVariableMapIsRefusedWhenTheStubIsDescribed() {
        CallActivityMock stub = registerCallActivityMock("child");

        assertThatThrownBy(() -> stub.onExecutionSetVariables(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables must not be null");
        assertThatThrownBy(() -> stub.onExecutionAddVariables(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("variables must not be null");
    }

    @Test
    void stepsRunInTheOrderOfTheCalls() {
        deploy(registerCallActivityMock("child")
                .onExecutionAddVariable("order", "a")
                .onExecutionDo(execution -> execution.setVariable("order", execution.getVariable("order") + "b"))
                .onExecutionDo(
                        "namedStep",
                        execution -> execution.setVariable("order", execution.getVariable("order") + "c")));

        ProcessInstance parent = startParent(Map.of());

        assertThat(runtimeService.getVariable(parent.getId(), "order")).isEqualTo("abc");
        assertThat(Expressions.<Object>getRegistered("namedStep")).isNotNull();
    }

    @Test
    void theStubEndsWithAnErrorThatABoundaryEventCatches() {
        deploy(registerCallActivityMock("child").onExecutionThrowError("CHILD_FAILED"));

        ProcessInstance parent = startParent(Map.of());

        assertThat(endedActivities(parent, "errored")).isEqualTo(1);
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void theStubEndsWithAnEscalation() {
        deploy(registerCallActivityMock("child").onExecutionThrowEscalation("CHILD_ESCALATED"));

        ProcessInstance parent = startParent(Map.of());

        assertThat(endedActivities(parent, "escalated")).isEqualTo(1);
        assertThat(endedActivities(parent, "errored")).isZero();
    }

    @Test
    void theEndOfTheStubCanBeSetOnlyOnce() {
        CallActivityMock stub = registerCallActivityMock("child").onExecutionThrowEscalation("CHILD_ESCALATED");

        assertThatThrownBy(() -> stub.onExecutionThrowError("CHILD_FAILED"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("the end of call activity mock 'child' is already set to escalation CHILD_ESCALATED");
        assertThatThrownBy(() -> stub.onExecutionThrowEscalation("OTHER"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("the end of call activity mock 'child' is already set to escalation CHILD_ESCALATED");

        CallActivityMock failing = registerCallActivityMock("child2").onExecutionThrowError("CHILD_FAILED");
        assertThatThrownBy(() -> failing.onExecutionThrowEscalation("X"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("the end of call activity mock 'child2' is already set to error CHILD_FAILED");
        assertThatThrownBy(() -> failing.onExecutionThrowError("Y"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("the end of call activity mock 'child2' is already set to error CHILD_FAILED");
    }

    @Test
    void theStubRunsIntoAnError() {
        deploy(registerCallActivityMock("child").onExecutionRunIntoError(new IllegalStateException("child broke")));

        assertThatThrownBy(() -> startParent(Map.of()))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("child broke");
    }

    @Test
    void theStubWaitsForAMessage() {
        deploy(registerCallActivityMock("child").onExecutionWaitForMessage("go"));

        ProcessInstance parent = startParent(Map.of());

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("child")
                        .count())
                .isEqualTo(1);
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(parent.getId())
                        .count())
                .isZero();

        runtimeService.createMessageCorrelation("go").correlate();

        assertThat(waitingTask(parent)).isEqualTo("afterChild");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("child")
                        .count())
                .isZero();
    }

    @Test
    void theStubWaitsForASignal() {
        deploy(registerCallActivityMock("child").onExecutionWaitForSignal("proceed"));

        ProcessInstance parent = startParent(Map.of());
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("child")
                        .count())
                .isEqualTo(1);

        runtimeService.signalEventReceived("proceed");

        assertThat(waitingTask(parent)).isEqualTo("afterChild");
    }

    @Test
    void theStubWaitsForATimerDuration() {
        deploy(registerCallActivityMock("child").onExecutionWaitForTimerWithDuration("PT1H"));

        ProcessInstance parent = startParent(Map.of());
        Job timer =
                managementService.createJobQuery().processDefinitionKey("child").singleResult();

        assertThat(timer.getDuedate()).isAfter(Date.from(Instant.now().plus(50, ChronoUnit.MINUTES)));
        assertThat(timer.getDuedate()).isBefore(Date.from(Instant.now().plus(70, ChronoUnit.MINUTES)));

        managementService.executeJob(timer.getId());

        assertThat(waitingTask(parent)).isEqualTo("afterChild");
    }

    @Test
    void theStubWaitsForATimerDate() {
        Date due = Date.from(Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS));
        deploy(registerCallActivityMock("child").onExecutionWaitForTimerWithDate(due));

        startParent(Map.of());

        assertThat(managementService
                        .createJobQuery()
                        .processDefinitionKey("child")
                        .singleResult()
                        .getDuedate())
                .isEqualTo(due);
    }

    @Test
    void theStubWaitsForATimerIsoDate() {
        deploy(registerCallActivityMock("child").onExecutionWaitForTimerWithDate("2099-12-31T10:15:30Z"));

        startParent(Map.of());

        assertThat(managementService
                        .createJobQuery()
                        .processDefinitionKey("child")
                        .singleResult()
                        .getDuedate())
                .isEqualTo(Date.from(Instant.parse("2099-12-31T10:15:30Z")));
    }

    @Test
    void theStubCorrelatesMessagesToOtherInstances() {
        deployments.add(repositoryService
                .createDeployment()
                .addClasspathResource("bpmn/message-waiter.bpmn")
                .deploy()
                .getId());
        ProcessInstance waiter = runtimeService.startProcessInstanceByKey("message-waiter");
        deploy(registerCallActivityMock("child").onExecutionSendMessage("wake"));

        ProcessInstance parent = startParent(Map.of());

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(waiter.getId())
                        .count())
                .isZero();
        assertThat(endedActivities(waiter, "end")).isEqualTo(1);
        assertThat(waitingTask(parent)).isEqualTo("afterChild");
    }

    @Test
    void theStubCorrelatesAMessageByBusinessKey() {
        deployments.add(repositoryService
                .createDeployment()
                .addClasspathResource("bpmn/message-waiter.bpmn")
                .deploy()
                .getId());
        ProcessInstance other = runtimeService.startProcessInstanceByKey("message-waiter", "order-1");
        ProcessInstance untouched = runtimeService.startProcessInstanceByKey("message-waiter", "order-2");
        deploy(registerCallActivityMock("child").onExecutionSendMessage("wake", "order-1"));

        startParent(Map.of());

        assertThat(endedActivities(other, "end")).isEqualTo(1);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(untouched.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theModelConfigurerAdjustsTheStubProcess() {
        deploy(registerCallActivityMock(
                        "child", process -> process.name("Mocked child").operatonVersionTag("v9"))
                .onExecutionAddVariable("x", 1));

        ProcessDefinition definition = repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey("child")
                .singleResult();

        assertThat(definition.getName()).isEqualTo("Mocked child");
        assertThat(definition.getVersionTag()).isEqualTo("v9");
        assertThat(definition.getHistoryTimeToLive()).isEqualTo(1);
        assertThat(definition.getResourceName()).isEqualTo("child.bpmn");
    }

    @Test
    void deployingAgainCreatesANewVersion() {
        CallActivityMock mock = registerCallActivityMock("child").onExecutionAddVariable("x", 1);

        Deployment first = mock.deploy(repositoryService);
        deployments.add(first.getId());
        deploy(mock);

        assertThat(repositoryService
                        .createProcessDefinitionQuery()
                        .processDefinitionKey("child")
                        .count())
                .isEqualTo(2);
    }

    @Test
    void stepsCannotBeAddedAfterTheModelIsBuilt() {
        CallActivityMock mock = registerCallActivityMock("child").onExecutionAddVariable("x", 1);
        mock.getModelInstance();

        assertThatThrownBy(() -> mock.onExecutionAddVariable("y", 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("model of call activity mock 'child' is already built");
        assertThatThrownBy(() -> mock.onExecutionWaitForMessage("m")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> mock.onExecutionThrowError("e")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> mock.onExecutionThrowEscalation("e")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aBlankProcessKeyIsRefused() {
        assertThatThrownBy(() -> registerCallActivityMock(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("processId must not be blank");
    }
}
