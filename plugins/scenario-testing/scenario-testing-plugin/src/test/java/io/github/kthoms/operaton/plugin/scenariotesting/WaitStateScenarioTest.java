/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** One scenario per wait state type, each run end to end on a real embedded engine. */
class WaitStateScenarioTest extends ScenarioFixtures {

    static BpmnModelInstance allWaitStates() {
        return Bpmn.createExecutableProcess("all-wait-states")
                .startEvent("start")
                .userTask("review")
                .receiveTask("payment")
                .message("payment-received")
                .intermediateCatchEvent("confirmation")
                .message("confirmation-received")
                .intermediateCatchEvent("shipped")
                .signal("goods-shipped")
                .intermediateCatchEvent("cooldown")
                .timerWithDuration("PT2H")
                .serviceTask("book")
                .operatonType("external")
                .operatonTopic("book")
                .endEvent("end")
                .done();
    }

    @Test
    void userTaskReceiveTaskMessageSignalTimerAndExternalTaskAreDrivenInOrder() {
        deploy(allWaitStates());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("review")).thenReturn(task -> task.complete(Map.of("approved", true)));
        when(scenario.waitsAtReceiveTask("payment")).thenReturn(message -> message.receive(Map.of("paid", 100)));
        when(scenario.waitsAtMessageIntermediateCatchEvent("confirmation")).thenReturn(message -> message.receive());
        when(scenario.waitsAtSignalIntermediateCatchEvent("shipped")).thenReturn(signal -> signal.receive());
        when(scenario.waitsAtTimerIntermediateEvent("cooldown")).thenReturn(timer -> {});
        when(scenario.waitsAtServiceTask("book")).thenReturn(task -> task.complete(Map.of("booked", "yes")));

        Scenario run = Scenario.run(scenario)
                .startByKey("all-wait-states", "order-1", Map.of("customer", "alice"))
                .execute();

        InOrder order = inOrder(scenario);
        for (String activity :
                new String[] {"start", "review", "payment", "confirmation", "shipped", "cooldown", "book", "end"}) {
            order.verify(scenario).hasStarted(activity);
            order.verify(scenario).hasCompleted(activity);
        }
        verify(scenario, never()).hasCanceled(anyString());

        String instanceId = run.instance(scenario).getId();
        assertThat(isEnded(instanceId)).isTrue();
        assertThat(run.instance(scenario).getBusinessKey()).isEqualTo("order-1");
        Map<String, Object> variables = new java.util.HashMap<>();
        for (HistoricVariableInstance variable : processEngine()
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .list()) {
            variables.put(variable.getName(), variable.getValue());
        }
        assertThat(variables)
                .containsOnly(
                        Map.entry("customer", "alice"),
                        Map.entry("approved", true),
                        Map.entry("paid", 100),
                        Map.entry("booked", "yes"));
    }

    @Test
    void waitStateWithoutActionFailsWithTheActivityNamed() {
        deploy(allWaitStates());
        ProcessScenario scenario = mock(ProcessScenario.class);

        org.assertj.core.api.ThrowableAssert.ThrowingCallable run =
                () -> Scenario.run(scenario).startByKey("all-wait-states").execute();

        org.assertj.core.api.Assertions.assertThatThrownBy(run)
                .isInstanceOf(AssertionError.class)
                .hasMessageMatching(
                        "Process Instance \\{all-wait-states:\\d+:[^,]+, [^}]+\\} waits at an unexpected UserTask 'review'\\.");
    }

    @Test
    void failureNamesTheTypeOfTheWaitStateThatHasNoAction() {
        deploy(allWaitStates());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("review")).thenReturn(task -> task.complete());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        Scenario.run(scenario).startByKey("all-wait-states").execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageMatching(
                        "Process Instance \\{all-wait-states:\\d+:[^,]+, [^}]+\\} waits at an unexpected ReceiveTask 'payment'\\.");
    }

    @Test
    void externalTasksOfSendTaskBusinessRuleTaskAndMessageEventsAreWaitStates() {
        deploy(Bpmn.createExecutableProcess("external-variants")
                .startEvent()
                .sendTask("notify")
                .operatonType("external")
                .operatonTopic("notify")
                .businessRuleTask("rate")
                .operatonType("external")
                .operatonTopic("rate")
                .intermediateThrowEvent("announce")
                .messageEventDefinition()
                .operatonType("external")
                .operatonTopic("announce")
                .messageEventDefinitionDone()
                .endEvent("last")
                .messageEventDefinition()
                .operatonType("external")
                .operatonTopic("last")
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtSendTask("notify")).thenReturn(task -> task.complete());
        when(scenario.waitsAtBusinessRuleTask("rate")).thenReturn(task -> task.complete(Map.of("rating", "A")));
        when(scenario.waitsAtMessageIntermediateThrowEvent("announce")).thenReturn(task -> task.complete());
        when(scenario.waitsAtMessageEndEvent("last")).thenReturn(task -> task.complete());

        Scenario run = Scenario.run(scenario).startByKey("external-variants").execute();

        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
        assertThat(completedActivityIds(run.instance(scenario).getId())).contains("notify", "rate", "announce", "last");
    }

    @Test
    void eventBasedGatewayActionPicksTheBranch() {
        deploy(eventGateway());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtEventBasedGateway("gateway"))
                .thenReturn(gateway -> gateway.getEventSubscription("onMessage").receive());

        Scenario run = Scenario.run(scenario).startByKey("event-gateway").execute();

        assertThat(completedActivityIds(run.instance(scenario).getId())).contains("viaMessage");
    }

    @Test
    void eventBasedGatewayTimerBranchWinsWhenNobodySendsTheMessage() {
        deploy(eventGateway());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtEventBasedGateway("gateway")).thenReturn(gateway -> {});

        Scenario run = Scenario.run(scenario).startByKey("event-gateway").execute();

        assertThat(completedActivityIds(run.instance(scenario).getId())).contains("viaTimer");
    }

    @Test
    void userTaskErrorBranchIsTakenWhenTheActionThrowsABpmnError() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("rejectable")
                .startEvent()
                .userTask("check")
                .endEvent("accepted")
                .moveToActivity("check")
                .boundaryEvent("rejected")
                .error("REJECTED")
                .endEvent("rejectedEnd")
                .done();
        deploy(model);
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("check")).thenReturn(task -> task.handleBpmnError("REJECTED"));

        Scenario run = Scenario.run(scenario).startByKey("rejectable").execute();

        verify(scenario).hasCompleted("rejectedEnd");
        verify(scenario, never()).hasStarted("accepted");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void conditionalIntermediateEventActionCanFulfilTheCondition() {
        deploy(Bpmn.createExecutableProcess("conditional")
                .startEvent()
                .intermediateCatchEvent("untilApproved")
                .conditionalEventDefinition()
                .condition("${approved}")
                .conditionalEventDefinitionDone()
                .endEvent("done")
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtConditionalIntermediateEvent("untilApproved"))
                .thenReturn(instance ->
                        processEngine().getRuntimeService().setVariable(instance.getId(), "approved", true));

        Scenario run = Scenario.run(scenario).startByKey("conditional").execute();

        verify(scenario).hasCompleted("done");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void startingFromBeforeAnActivitySkipsEarlierWaitStates() {
        deploy(allWaitStates());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtServiceTask("book")).thenReturn(task -> task.complete());

        Scenario.run(scenario).startByKey("all-wait-states").fromBefore("book").execute();

        verify(scenario, never()).hasStarted("review");
        verify(scenario).hasCompleted("book");
        verify(scenario).hasCompleted("end");
    }

    @Test
    void messageStartsTheProcess() {
        deploy(Bpmn.createExecutableProcess("message-started")
                .startEvent("orderReceived")
                .message("order-received")
                .userTask("pack")
                .endEvent()
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("pack")).thenReturn(task -> task.complete());

        Scenario run = Scenario.run(scenario)
                .startByMessage("order-received", Map.of("sku", "X-1"))
                .execute();

        verify(scenario).hasCompleted("pack");
        assertThat(run.instances(scenario)).hasSize(1);
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void aScenarioRunCanBeExecutedOnlyOnce() {
        deploy(allWaitStates());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtServiceTask("book")).thenReturn(task -> task.complete());
        var executable = Scenario.run(scenario).startByKey("all-wait-states").fromBefore("book");
        executable.execute();

        org.assertj.core.api.Assertions.assertThatThrownBy(executable::execute)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Scenarios may use execute() just once per Scenario.run()");
    }

    private static BpmnModelInstance eventGateway() {
        return Bpmn.createExecutableProcess("event-gateway")
                .startEvent()
                .eventBasedGateway()
                .id("gateway")
                .intermediateCatchEvent("onMessage")
                .message("gateway-message")
                .endEvent("viaMessage")
                .moveToLastGateway()
                .intermediateCatchEvent("onTimeout")
                .timerWithDuration("PT1H")
                .endEvent("viaTimer")
                .done();
    }

    private java.util.List<String> completedActivityIds(String processInstanceId) {
        return processEngine()
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .filter(a -> !a.isCanceled())
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
