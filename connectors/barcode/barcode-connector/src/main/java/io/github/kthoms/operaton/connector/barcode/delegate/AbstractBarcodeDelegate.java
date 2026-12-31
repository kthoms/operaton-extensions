/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.delegate;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.internal.LongText;
import io.github.kthoms.operaton.connector.barcode.internal.Outputs;
import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.bpm.model.bpmn.instance.ExtensionElements;
import org.operaton.bpm.model.bpmn.instance.FlowElement;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputOutput;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputParameter;

/**
 * Common part of the two delegates: reads the parameters of the operation from the <em>local</em> variables of the
 * activity (its input parameters), which keeps the singleton delegate free of per-task state and thread-safe, and
 * writes every output as a local variable named {@code barcode} plus the capitalized output name
 * ({@code barcodeImage}, {@code barcodeText}, ...).
 *
 * <p>Only the parameter names of the operation are read, and, when the service task has an {@code inputOutput}
 * element, only the ones it declares as input parameters: a process variable that is not mapped in is never picked up,
 * even when it is named like a parameter. An input parameter named like a credential ({@code password}, {@code token},
 * {@code secret}, {@code apiKey}, {@code authorization}, {@code username}, compared case-insensitively) fails the
 * task: the connector takes no credentials. A task inside a subprocess or a multi-instance body therefore declares
 * its inputs with an {@code inputOutput} element (which creates the local variables of the activity), for example
 * {@code <operaton:inputParameter name="image">${image}</operaton:inputParameter>}. A service task without an
 * {@code inputOutput} element reads the parameter-named local variables of its execution, and the credential-name
 * check then looks at all of them; on a task that is no scope of its own these are the variables of the enclosing
 * scope. Thread-safe: immutable apart from the thread-safe service.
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

    /** Names that look like credentials, lower case: never call input. */
    private static final Set<String> CREDENTIAL_NAMES = Set.of(
            "password",
            "passwd",
            "secret",
            "token",
            "accesstoken",
            "bearertoken",
            "apikey",
            "api_key",
            "authorization",
            "username",
            "credentials");

    @Override
    public void execute(DelegateExecution execution) {
        Set<String> declared = declaredInputs(execution);
        // the names only: reading the variables would deserialize every object variable of the scope
        Set<String> passed = declared != null ? declared : execution.getVariableNamesLocal();
        for (String name : passed) {
            if (CREDENTIAL_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new BarcodeConnectorException(
                        ("Unknown parameter '%s' for the barcode delegate: the connector takes no credentials%s")
                                .formatted(
                                        name,
                                        declared != null
                                                ? ""
                                                : "; the task has no inputOutput element, so every local variable of"
                                                        + " its execution counts as an input: declare the inputs with"
                                                        + " an inputOutput element"));
            }
        }
        Map<String, Object> parameters = new HashMap<>();
        for (String name : operation.parameters()) {
            if ((declared == null || declared.contains(name)) && execution.hasVariableLocal(name)) {
                TypedValue typed = execution.getVariableLocalTyped(name);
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

    /**
     * The names of the input parameters the activity declares, or {@code null} when the activity has no
     * {@code inputOutput} element or the execution is not at a BPMN element.
     */
    private static Set<String> declaredInputs(DelegateExecution execution) {
        FlowElement element = execution.getBpmnModelElementInstance();
        if (element == null) {
            return null;
        }
        ExtensionElements extensions = element.getExtensionElements();
        if (extensions == null) {
            return null;
        }
        OperatonInputOutput inputOutput = extensions
                .getElementsQuery()
                .filterByType(OperatonInputOutput.class)
                .singleResult();
        if (inputOutput == null) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (OperatonInputParameter parameter : inputOutput.getOperatonInputParameters()) {
            names.add(parameter.getOperatonName());
        }
        return names;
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
