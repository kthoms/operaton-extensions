/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.connector;

import io.github.kthoms.operaton.connector.datatransform.internal.LongText;
import io.github.kthoms.operaton.connector.datatransform.operation.DataTransformAction;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate that runs a transformation; the alternative to the {@code data-transform} connector with the
 * same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="mapOrder" operaton:delegateExpression="${dataTransform}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">JSONATA</operaton:inputParameter>
 *     <operaton:inputParameter name="inputVariable">vendorOrder</operaton:inputParameter>
 *     <operaton:inputParameter name="expressionResource">mappings/order.jsonata</operaton:inputParameter>
 *     <operaton:outputParameter name="order">${dataTransformResult}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code dataTransform} plus the
 * capitalized output name: {@code dataTransformResult}, {@code dataTransformFound}, {@code dataTransformSize},
 * {@code dataTransformOperation}. Output parameters can map them out. A text result longer than the
 * {@code stringVariableLimit} of the plugin (default 2000; a string variable is stored in at most 2000 characters on
 * Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same
 * {@code String} (needs Spin JSON in the engine; without it the call fails with an explanation instead of a database
 * error at flush time). See {@link DataTransformAction} for the parameters. Thread-safe: immutable apart from the
 * thread-safe service.
 */
public class DataTransformDelegate implements JavaDelegate {

    private final DataTransformService service;
    private final int stringVariableLimit;

    /**
     * @param service the service to run; its settings carry the {@code stringVariableLimit}
     */
    public DataTransformDelegate(DataTransformService service) {
        this.service = Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(service.settings().stringVariableLimit());
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : DataTransformAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = DataTransformAction.execute(service, parameters, execution);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "dataTransform" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                LongText.value(value, stringVariableLimit, configuration)));
    }
}
