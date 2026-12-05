/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that emits a CloudEvent; the alternative to the {@code cloudevents} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="announce" operaton:delegateExpression="${cloudevents}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="type">com.acme.order.shipped</operaton:inputParameter>
 *     <operaton:inputParameter name="data">${shipmentJson}</operaton:inputParameter>
 *     <operaton:outputParameter name="eventId">${cloudeventsId}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output becomes a local variable of the activity named {@code cloudevents} plus the capitalized output name:
 * {@code cloudeventsId}, {@code cloudeventsStatus}, ... See {@link EmitAction} for the parameters. Thread-safe.
 */
public class CloudEventsDelegate implements JavaDelegate {

    private final CloudEventTargets targets;

    /** Creates the delegate. */
    public CloudEventsDelegate(CloudEventTargets targets) {
        this.targets = Objects.requireNonNull(targets, "targets");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : EmitAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = EmitAction.execute(targets, parameters, execution);
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "cloudevents" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
