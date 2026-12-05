/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import io.github.kthoms.operaton.plugin.scenariotesting.act.*;
import io.github.kthoms.operaton.plugin.scenariotesting.run.Runnable;
import io.github.kthoms.operaton.plugin.scenariotesting.run.Runner;

/**
 * @author Martin Schimak
 */
public interface ProcessScenario extends Runnable {

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * user task (waitstate) with the activity id provided.
     *
     * @param activityId the activity id of the user task reached.
     * @return action to be executed when process reaches the user
     * task (waitstate) with the activity id provided.
     */
    UserTaskAction waitsAtUserTask(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * timer intermediate event (waitstate) with the activity id
     * provided.
     *
     * @param activityId the activity id of the timer intermediate
     *                   event reached.
     * @return action to be executed when process reaches the timer
     * intermediate event (waitstate) with the activity id provided.
     */
    TimerIntermediateEventAction waitsAtTimerIntermediateEvent(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * message intermediate catch event (waitstate) with the
     * activity id provided.
     *
     * @param activityId the activity id of the message intermediate
     *                   catch event reached.
     * @return action to be executed when process reaches the message
     * intermediate catch event (waitstate) with the activity id
     * provided.
     */
    MessageIntermediateCatchEventAction waitsAtMessageIntermediateCatchEvent(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * receive task (waitstate) with the activity id provided.
     *
     * @param activityId the activity id of the receive task reached.
     * @return action to be executed when process reaches the receive
     * task (waitstate) with the activity id provided.
     */
    ReceiveTaskAction waitsAtReceiveTask(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * signal intermediate catch event (waitstate) with the
     * activity id provided.
     *
     * @param activityId the activity id of the signal intermediate
     *                   catch event reached.
     * @return action to be executed when process reaches the signal
     * intermediate catch event (waitstate) with the activity id
     * provided.
     */
    SignalIntermediateCatchEventAction waitsAtSignalIntermediateCatchEvent(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process runs the
     * call activity with the activity id provided.
     *
     * @param activityId the activity id of the call activity.
     * @return scenario runner to be executed when process runs
     * the call activity with the activity id provided.
     */
    Runner runsCallActivity(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * mocked call activity (wait state) with the activity id provided.
     *
     * @param activityId the activity id of the signal intermediate
     *                   catch event reached.
     * @return action to be executed when process reaches the mocked
     * call activity (wait state) with the activity id provided.
     */
    MockedCallActivityAction waitsAtMockedCallActivity(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * event based gateway (waitstate) with the activity id provided.
     *
     * @param activityId the activity id of the event based gateway
     *                   reached.
     * @return action to be executed when process reaches the event
     * based gateway (waitstate) with the activity id provided.
     */
    EventBasedGatewayAction waitsAtEventBasedGateway(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * service task (waitstate) with the activity id provided.
     * Note that a service task is only a waitstate in case you
     * implement it by means of a Camunda BPM ExternalTask.
     *
     * @param activityId the activity id of the send task
     *                   (external task) reached.
     * @return action to be executed when process reaches the
     * service task (external task waitstate) with the activity
     * id provided.
     */
    ServiceTaskAction waitsAtServiceTask(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * send task (waitstate) with the activity id provided.
     * Note that a send task is only a waitstate in case you
     * implement it by means of a Camunda BPM ExternalTask.
     *
     * @param activityId the activity id of the send task
     *                   (external task) reached.
     * @return action to be executed when process reaches the
     * service task (external task waitstate) with the activity
     * id provided.
     */
    SendTaskAction waitsAtSendTask(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * message intermediate throw event (waitstate) with the
     * activity id provided. Note that a message intermediate
     * throw event is only a waitstate in case you implement
     * it by means of a Camunda BPM ExternalTask.
     *
     * @param activityId the activity id of the message intermediate
     *                   throw event (external task) reached.
     * @return action to be executed when process reaches the message
     * intermediate throw event (external task waitstate) with the
     * activity id provided.
     */
    MessageIntermediateThrowEventAction waitsAtMessageIntermediateThrowEvent(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * message end event (waitstate) with the activity id provided.
     * Note that a message intermediate throw event is only a
     * waitstate in case you implement it by means of a Camunda BPM
     * ExternalTask.
     *
     * @param activityId the activity id of the message end event
     *                   (external task) reached.
     * @return action to be executed when process reaches the message
     * end event (external task waitstate) with the activity id provided.
     */
    MessageEndEventAction waitsAtMessageEndEvent(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * business rule task (waitstate) with the activity id provided.
     * Note that a business rule task is only a waitstate in case you
     * implement it by means of a Camunda BPM ExternalTask.
     *
     * @param activityId the activity id of the business rule task
     *                   (external task) reached.
     * @return action to be executed when process reaches the
     * business rule task (external task waitstate) with the activity
     * id provided.
     */
    BusinessRuleTaskAction waitsAtBusinessRuleTask(String activityId);

    /**
     * By implementing - or stubbing/mocking - this method, you
     * define what should be done when the process reaches the
     * conditional intermediate event (waitstate) with the activity id
     * provided.
     *
     * @param activityId the activity id of the conditional intermediate
     *                   event reached.
     * @return action to be executed when process reaches the conditional
     * intermediate event (waitstate) with the activity id provided.
     */
    ConditionalIntermediateEventAction waitsAtConditionalIntermediateEvent(String activityId);
}
