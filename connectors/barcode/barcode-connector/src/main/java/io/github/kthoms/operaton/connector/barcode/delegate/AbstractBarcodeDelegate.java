/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.delegate;

import io.github.kthoms.operaton.connector.barcode.internal.LongText;
import io.github.kthoms.operaton.connector.barcode.internal.Outputs;
import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Common part of the two delegates: reads the parameters of the operation from the variables visible to the activity,
 * resolved through the scope chain (its input parameters first, then the variables of the enclosing scopes up to the
 * process, so a task inside a subprocess or a multi-instance body sees the process variables), which keeps the
 * singleton delegate free of per-task state and thread-safe, and writes every output as a local variable named
 * {@code barcode} plus the capitalized output name ({@code barcodeImage}, {@code barcodeText}, ...). Only the
 * parameters of the operation are read; other variables are left alone. Thread-safe: immutable apart from the
 * thread-safe service.
 */
abstract class AbstractBarcodeDelegate implements JavaDelegate {

    private final BarcodeService service;
    private final int stringVariableLimit;
    private final BarcodeAction.Operation operation;

    AbstractBarcodeDelegate(BarcodeService service, int stringVariableLimit, BarcodeAction.Operation operation) {
        this.service = Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : operation.parameters()) {
            if (execution.hasVariable(name)) {
                TypedValue typed = execution.getVariableTyped(name);
                // the image keeps its typed value (a file variable); every other parameter is a plain value
                parameters.put(name, BarcodeAction.IMAGE.equals(name) ? typed : typed.getValue());
            }
        }
        Map<String, Object> outputs = BarcodeAction.execute(
                service, operation, parameters, execution, stringVariableLimit, BarcodeAction.Surface.DELEGATE);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        outputs.forEach((name, value) ->
                execution.setVariableLocal(variableName(name), value(name, value, outputs, configuration)));
    }

    /** The variable of an output: {@code barcode} plus the capitalized output name. */
    static String variableName(String output) {
        return "barcode" + Character.toUpperCase(output.charAt(0)) + output.substring(1);
    }

    private Object value(
            String name, Object value, Map<String, Object> outputs, ProcessEngineConfigurationImpl configuration) {
        if ("image".equals(name) && value instanceof byte[] bytes) {
            return Outputs.image(bytes, (String) outputs.get("fileName"), (String) outputs.get("mediaType"));
        }
        return Outputs.value(value, stringVariableLimit, configuration);
    }
}
