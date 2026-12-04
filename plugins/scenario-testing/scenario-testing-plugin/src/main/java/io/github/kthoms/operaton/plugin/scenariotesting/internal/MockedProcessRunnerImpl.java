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
import io.github.kthoms.operaton.plugin.scenariotesting.act.*;
import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferred;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.TaskDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractMockedCallActivityDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.run.Runner;
import java.util.Map;

/**
 * @author Martin Schimak
 */
public class MockedProcessRunnerImpl extends ProcessRunnerImpl {

    public MockedProcessRunnerImpl(final MockedCallActivityAction action) {

        super(null, new ProcessScenario() {

            @Override
            public UserTaskAction waitsAtUserTask(String activityId) {

                return new UserTaskAction() {

                    @Override
                    public void execute(final TaskDelegate task) throws Exception {

                        action.execute(new AbstractMockedCallActivityDelegate(task) {

                            @Override
                            public void complete() {
                                task.complete();
                            }

                            @Override
                            public void complete(Map<String, Object> variables) {
                                task.complete(variables);
                            }

                            @Override
                            public Map<String, Object> getVariables() {
                                return task.getVariables();
                            }

                            @Override
                            public void handleBpmnError(String errorCode) {
                                task.handleBpmnError(errorCode);
                            }

                            @Override
                            public void handleBpmnError(String errorCode, Map<String, Object> variables) {
                                task.handleBpmnError(errorCode, variables);
                            }

                            @Override
                            public void handleEscalation(String escalationCode) {
                                task.handleEscalation(escalationCode);
                            }

                            @Override
                            public void handleEscalation(String escalationCode, Map<String, Object> variables) {
                                task.handleEscalation(escalationCode, variables);
                            }

                            @Override
                            public void defer(String period, Deferred action) {
                                task.defer(period, action);
                            }

                            @Override
                            public ProcessInstanceDelegate getProcessInstance() {
                                return task.getProcessInstance();
                            }
                        });
                    }
                };
            }

            @Override
            public TimerIntermediateEventAction waitsAtTimerIntermediateEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public MessageIntermediateCatchEventAction waitsAtMessageIntermediateCatchEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public ReceiveTaskAction waitsAtReceiveTask(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public SignalIntermediateCatchEventAction waitsAtSignalIntermediateCatchEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public Runner runsCallActivity(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public MockedCallActivityAction waitsAtMockedCallActivity(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public EventBasedGatewayAction waitsAtEventBasedGateway(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public ServiceTaskAction waitsAtServiceTask(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public SendTaskAction waitsAtSendTask(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public MessageIntermediateThrowEventAction waitsAtMessageIntermediateThrowEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public MessageEndEventAction waitsAtMessageEndEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public BusinessRuleTaskAction waitsAtBusinessRuleTask(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public ConditionalIntermediateEventAction waitsAtConditionalIntermediateEvent(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public void hasStarted(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public void hasFinished(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public void hasCompleted(String activityId) {
                throw new IllegalStateException();
            }

            @Override
            public void hasCanceled(String activityId) {
                throw new IllegalStateException();
            }
        });
    }

    @Override
    public void setExecuted() {
        // Overridden in order not to set executed anything for mocked processes
    }
}
