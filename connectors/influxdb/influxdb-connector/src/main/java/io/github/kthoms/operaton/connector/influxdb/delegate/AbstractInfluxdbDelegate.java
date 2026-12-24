/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.delegate;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbException;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbOperation;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbRegistry;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.model.bpmn.instance.ExtensionElements;
import org.operaton.bpm.model.bpmn.instance.FlowElement;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputOutput;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputParameter;

/**
 * The shared behaviour of the InfluxDB delegates: the {@link JavaDelegate} alternative to an {@code
 * influxdb-*} connector. It takes the same parameters, read only from the service task's declared <em>input
 * parameters</em> ({@code operaton:inputOutput}), and writes the results as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code influxdb}).
 *
 * <p>Only the documented parameter names, and only when the task declares them as input parameters, are
 * read; any other variable is ignored, also a process variable named {@code url} or {@code org}. An <em>input parameter of the
 * task</em> named like a credential or an endpoint ({@code token}, {@code url}, {@code org} ... compared
 * case-insensitively) fails the task, because those are configuration, never call input.
 *
 * <p>Result texts pass through {@link LongText}: a text longer than
 * the {@code string-variable-limit} (default 2000) is stored as a JSON object value, which needs Spin
 * JSON in the engine and reads back as the same {@code String}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the configuration through the engine that runs the task.
 */
public abstract class AbstractInfluxdbDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The longest text a write or delete result holds: a version text of at most 64 characters. */
    static final int RESULT_TEXT_LENGTH = 64;

    private final InfluxdbOperation operation;
    private final List<String> parameters;
    private final InfluxdbRegistry registry;

    AbstractInfluxdbDelegate(InfluxdbOperation operation, List<String> parameters, InfluxdbRegistry registry) {
        this.operation = operation;
        this.parameters = parameters;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        // only the input parameters the task declares are read; one named like a credential or an endpoint fails the
        // task, as it does for the connector; every other variable, also a process variable named url or org, is
        // ignored
        Set<String> declared = inputParameterNames(execution);
        InfluxdbRegistry.rejectForbiddenParameters(declared, operation.connectorId());
        Map<String, Object> input = new LinkedHashMap<>();
        for (String name : parameters) {
            if (declared.contains(name) && locals.containsKey(name)) {
                input.put(name, locals.get(name));
            }
        }
        input.remove(RESULT_PREFIX);
        Object configured = declared.contains(RESULT_PREFIX) ? locals.get(RESULT_PREFIX) : null;
        if (configured != null && configured.toString().isBlank()) {
            throw new InfluxdbException(
                    operation.connectorId() + ": parameter '" + RESULT_PREFIX + "' must not be blank");
        }
        String prefix = configured == null ? "influxdb" : configured.toString().trim();
        InfluxdbRegistry services = registry != null ? registry : InfluxdbRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = services.stringVariableLimit();
        if (operation != InfluxdbOperation.QUERY && RESULT_TEXT_LENGTH > limit) {
            // find out now, not after InfluxDB confirmed the call, that the engine cannot store the
            // result: the job retry would repeat the write or delete
            LongText.requireStorable(
                    configuration,
                    operation.connectorId(),
                    "the result may hold a text of " + RESULT_TEXT_LENGTH
                            + " characters and the string-variable-limit is only " + limit);
        }
        Map<String, Object> result = services.execute(operation, input);
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() == null) {
                // a result InfluxDB did not confirm readably (ERR-9) leaves its variable unset
                continue;
            }
            String variable = prefix + capitalize(entry.getKey());
            if (entry.getKey().equals("rows")) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> rows = (List<Map<String, Object>>) entry.getValue();
                execution.setVariable(
                        prefix + "RowsJson", LongText.textValue(InfluxdbRegistry.rowsJson(rows), limit, configuration));
            } else {
                execution.setVariable(variable, LongText.value(entry.getValue(), limit, configuration));
            }
        }
    }

    /** The names of the input parameters ({@code operaton:inputOutput}) of the service task being executed. */
    private static Set<String> inputParameterNames(DelegateExecution execution) {
        Set<String> names = new LinkedHashSet<>();
        FlowElement element = execution.getBpmnModelElementInstance();
        ExtensionElements extensions = element == null ? null : element.getExtensionElements();
        if (extensions != null) {
            for (OperatonInputOutput inputOutput : extensions
                    .getElementsQuery()
                    .filterByType(OperatonInputOutput.class)
                    .list()) {
                for (OperatonInputParameter parameter : inputOutput.getOperatonInputParameters()) {
                    names.add(parameter.getOperatonName());
                }
            }
        }
        return names;
    }

    private static String capitalize(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
