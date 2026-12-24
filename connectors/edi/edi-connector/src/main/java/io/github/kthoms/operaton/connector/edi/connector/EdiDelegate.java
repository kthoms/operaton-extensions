/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/iso20022 (Iso20022Delegate.java) of this repository; the names, the parameter set and the exceptions were changed.
 */
package io.github.kthoms.operaton.connector.edi.connector;

import io.github.kthoms.operaton.connector.edi.message.EdiService;
import io.github.kthoms.operaton.connector.edi.operation.EdiAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that runs an EDI operation; the alternative to the {@code edi} connector with the
 * same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe (adapted from {@code connectors/spreadsheet}):
 *
 * <pre>{@code
 * <serviceTask id="parseOrder" operaton:delegateExpression="${edi}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">PARSE</operaton:inputParameter>
 *     <operaton:inputParameter name="documentVariable">order</operaton:inputParameter>
 *     <operaton:outputParameter name="interchange">${ediInterchange}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code edi} plus the capitalized
 * output name: {@code ediInterchange}, {@code ediTransactionCount}, {@code ediDocument},
 * {@code ediValid} and so on. Output parameters can map them out. See {@link EdiAction} for the
 * parameters. The delegate reads only the names listed in {@link EdiAction#PARAMETERS} from the local variables
 * and ignores any other, because it cannot tell an unknown input parameter from another local variable (a misspelled
 * optional parameter is simply missing); use the connector where unknown parameters must fail. Thread-safe: immutable apart from the thread-safe service.
 */
public class EdiDelegate implements JavaDelegate {

    private final EdiService service;

    public EdiDelegate(EdiService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : EdiAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = EdiAction.execute(service, parameters, execution);
        outputs.forEach((name, value) ->
                execution.setVariableLocal("edi" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
