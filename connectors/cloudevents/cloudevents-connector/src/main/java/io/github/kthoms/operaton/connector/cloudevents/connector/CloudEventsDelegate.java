/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
import java.util.HashMap;
import java.util.List;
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
 * {@code cloudeventsId}, {@code cloudeventsStatus}, ... A generated event id, a source taken from the target's
 * {@code defaultSource} and a default target's name longer than the {@code string-variable-limit} are stored as a JSON
 * object value (see {@link LongText}); the other outputs are the process's own inputs and are stored as they are. See {@link EmitAction} for the parameters. Thread-safe.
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
        Map<String, Object> outputs = EmitAction.execute(
                targets, parameters, execution, known -> refuseUnstorable(known, parameters, configuration));
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "cloudevents" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                // CFG-9: only a text the process passed in is handed back as it is; the generated id and a source or
                // target taken from the configuration are the connector's own and go through LongText
                handedBack(name, value, parameters)
                        ? value
                        : LongText.value(value, stringVariableLimit, configuration)));
    }

    /** The text outputs that are not an enum name: the ones that can be the process's input or the connector's own. */
    private static final List<String> TEXT_OUTPUTS = List.of("id", "type", "source", "target");

    /**
     * Whether an output is the text the process passed in for the parameter of the same name ({@code id}, {@code type},
     * {@code source}, {@code target}), handed back unchanged. An id that was generated, a {@code source} defaulted from
     * the target's {@code defaultSource} and a {@code target} defaulted to the default target are not: the connector
     * builds them. The {@code mode} and {@code deliveryMode} outputs are enum names of at most 12 characters, and the
     * {@code status} is a number.
     */
    private static boolean handedBack(String name, Object value, Map<String, Object> parameters) {
        if (!TEXT_OUTPUTS.contains(name)) {
            return true;
        }
        Object given = parameters.get(name);
        return value instanceof String text && given != null && text.equals(given.toString());
    }

    /**
     * The text outputs the connector builds (the generated id, a {@code source} taken from the target's
     * {@code defaultSource}, a {@code target} that is the default target) are known before the send; the others are the
     * process's own inputs handed back as they are. A send must not fail while storing its result: with an
     * {@code IMMEDIATE} delivery the job would run again and send the event a second time. So when such an output is
     * longer than the {@code string-variable-limit} and the engine cannot store a JSON object value, the send is refused
     * before it; outputs that fit are never refused.
     */
    private Map<String, Object> refuseUnstorable(
            Map<String, Object> known, Map<String, Object> parameters, ProcessEngineConfigurationImpl configuration) {
        String longestName = null;
        int longest = 0;
        for (String name : TEXT_OUTPUTS) {
            Object value = known.get(name);
            if (value instanceof String text && !handedBack(name, text, parameters) && text.length() > longest) {
                longest = text.length();
                longestName = name;
            }
        }
        if (longestName != null && longest > stringVariableLimit) {
            LongText.requireStorable(
                    configuration,
                    "emit",
                    "the "
                            + switch (longestName) {
                                case "id" -> "generated event id";
                                case "source" -> "source (the target's defaultSource)";
                                case "target" -> "target name (the default target)";
                                default -> longestName;
                            }
                            + " has " + longest + " characters and the string-variable-limit is only "
                            + stringVariableLimit,
                    longest);
        }
        return known;
    }
}
