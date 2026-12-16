/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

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
 * {@code cloudeventsId}, {@code cloudeventsStatus}, ... A generated event id longer than the {@code
 * string-variable-limit} is stored as a JSON object value (see {@link LongText}); the other outputs are the process's
 * own inputs and are stored as they are. See {@link EmitAction} for the parameters. Thread-safe.
 */
public class CloudEventsDelegate implements JavaDelegate {

    private final CloudEventTargets targets;
    private final int stringVariableLimit;

    /** Creates the delegate with the default {@code string-variable-limit} (2000). */
    public CloudEventsDelegate(CloudEventTargets targets) {
        this(targets, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * Creates the delegate.
     *
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000; a longer one becomes a JSON
     *     object value (needs Spin JSON)
     * @throws IllegalArgumentException when the limit is outside 1 to 4000
     */
    public CloudEventsDelegate(CloudEventTargets targets, int stringVariableLimit) {
        this.targets = Objects.requireNonNull(targets, "targets");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : EmitAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object given = parameters.get(EmitAction.ID);
        boolean idGenerated = given == null || given.toString().isBlank();
        Map<String, Object> outputs = EmitAction.execute(
                targets, parameters, execution, known -> refuseUnstorable(known, idGenerated, configuration));
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "cloudevents" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                // CFG-9: type, source, target and the enum names are values the process (or the configuration)
                // supplied, handed back as they are; only an id the connector generated is converted
                idGenerated && "id".equals(name) ? LongText.value(value, stringVariableLimit, configuration) : value));
    }

    /**
     * The one text output the connector builds is the generated id (a UUID of 36 characters), known before the send;
     * the other outputs are the process's own input handed back and are stored as they are. A send must not fail while
     * storing its result: with an {@code IMMEDIATE} delivery the job would run again and send the event a second time.
     * So when a generated id is longer than the {@code string-variable-limit} and the engine cannot store a JSON
     * object value, the send is refused before it; an id that fits is never refused.
     */
    private Map<String, Object> refuseUnstorable(
            Map<String, Object> known, boolean idGenerated, ProcessEngineConfigurationImpl configuration) {
        Object id = known.get("id");
        int length = id instanceof String text ? text.length() : 0;
        if (idGenerated && length > stringVariableLimit) {
            LongText.requireStorable(
                    configuration,
                    "emit",
                    "the generated event id has " + length + " characters and the string-variable-limit is only "
                            + stringVariableLimit,
                    length);
        }
        return known;
    }
}
