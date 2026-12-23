/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.connector;

import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import io.github.kthoms.operaton.connector.iso20022.operation.Iso20022Action;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that runs an ISO 20022 operation; the alternative to the {@code iso20022} connector with the
 * same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe (adapted from {@code connectors/spreadsheet}):
 *
 * <pre>{@code
 * <serviceTask id="parseStatement" operaton:delegateExpression="${iso20022}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">PARSE_CAMT053</operaton:inputParameter>
 *     <operaton:inputParameter name="documentVariable">statement</operaton:inputParameter>
 *     <operaton:outputParameter name="entries">${iso20022Entries}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code iso20022} plus the capitalized
 * output name: {@code iso20022Entries}, {@code iso20022EntryCount}, {@code iso20022Document},
 * {@code iso20022ControlSum} and so on. Output parameters can map them out. See {@link Iso20022Action} for the
 * parameters. The delegate reads only the names listed in {@link Iso20022Action#PARAMETERS} from the local variables
 * and ignores any other, because it cannot tell an unknown input parameter from another local variable (a misspelled
 * optional parameter is simply missing); use the connector where unknown parameters must fail. Thread-safe: immutable apart from the thread-safe service.
 */
public class Iso20022Delegate implements JavaDelegate {

    private final Iso20022Service service;

    public Iso20022Delegate(Iso20022Service service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : Iso20022Action.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = Iso20022Action.execute(service, parameters, execution);
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "iso20022" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
