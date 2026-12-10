/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.connector;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import io.github.kthoms.operaton.connector.spreadsheet.operation.SpreadsheetAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that runs a spreadsheet operation; the alternative to the {@code spreadsheet} connector with
 * the same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="readPrices" operaton:delegateExpression="${spreadsheet}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">READ</operaton:inputParameter>
 *     <operaton:inputParameter name="documentVariable">priceList</operaton:inputParameter>
 *     <operaton:outputParameter name="prices">${spreadsheetRows}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code spreadsheet} plus the
 * capitalized output name: {@code spreadsheetRows}, {@code spreadsheetRowCount}, {@code spreadsheetHeaders},
 * {@code spreadsheetSheet}, {@code spreadsheetDocument}, {@code spreadsheetSize}. Output parameters can map them out.
 * See {@link SpreadsheetAction} for the parameters. Thread-safe: immutable apart from the thread-safe service.
 */
public class SpreadsheetDelegate implements JavaDelegate {

    private final SpreadsheetService service;

    public SpreadsheetDelegate(SpreadsheetService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : SpreadsheetAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = SpreadsheetAction.execute(service, parameters, execution);
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "spreadsheet" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
