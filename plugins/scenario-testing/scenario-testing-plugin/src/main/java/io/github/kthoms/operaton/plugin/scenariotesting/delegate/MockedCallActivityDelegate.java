/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.delegate;

import java.util.Map;

/**
 * @author Martin Schimak
 */
public interface MockedCallActivityDelegate extends TaskDelegate {

    /**
     * Complete this external task.
     *
     */
    void complete();

    /**
     * Complete this external task and deliver a map of additional
     * information created by the external worker and to be stored
     * as process instance variables.
     *
     */
    void complete(Map<String, Object> variables);

    /**
     * Handle a BPMN error raised within the call activity.
     *
     * @param errorCode of the BPMN error raised
     */
    void handleBpmnError(String errorCode);

    /**
     * Handle a BPMN error raised within the call activity and
     * deliver a map of additional information to be stored as
     * process instance variables.
     *
     * @param errorCode of the BPMN error raised
     * @param variables the process variables to be stored
     */
    void handleBpmnError(String errorCode, Map<String, Object> variables);

    /**
     * Handle a BPMN escalation raised within the call activity.
     *
     * @param escalationCode of the BPMN escalation raised
     */
    void handleEscalation(String escalationCode);

    /**
     * Handle a BPMN escalation raised within the call activity
     * and deliver a map of additional information to be stored as
     * process instance variables.
     *
     * @param escalationCode of the BPMN escalation raised
     * @param variables      the process variables to be stored
     */
    void handleEscalation(String escalationCode, Map<String, Object> variables);
}
