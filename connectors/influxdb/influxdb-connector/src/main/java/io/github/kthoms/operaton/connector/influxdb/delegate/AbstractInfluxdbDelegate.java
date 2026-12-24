/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.delegate;

import io.github.kthoms.operaton.connector.influxdb.InfluxdbOperation;
import io.github.kthoms.operaton.connector.influxdb.InfluxdbRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The shared behaviour of the InfluxDB delegates: the {@link JavaDelegate} alternative to an {@code
 * influxdb-*} connector. It takes the same parameters, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}) and the local variables, and writes the results as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code influxdb}).
 *
 * <p>Only the documented parameter names are read from the local variables; any other local variable
 * of the execution is ignored, except one named like a credential or an endpoint ({@code token},
 * {@code url}, {@code org} ... compared case-insensitively): that fails the task, because those are
 * configuration, never call input. Result texts pass through {@link LongText}: a text longer than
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
        // a local variable named like a credential or an endpoint fails the task, as it does for the
        // connector; every other undocumented local variable is ignored
        InfluxdbRegistry.rejectForbiddenParameters(locals.keySet(), operation.connectorId());
        Map<String, Object> input = new LinkedHashMap<>();
        for (String name : parameters) {
            if (locals.containsKey(name)) {
                input.put(name, locals.get(name));
            }
        }
        input.remove(RESULT_PREFIX);
        input.remove(RESULT_PREFIX);
        Object configured = locals.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "influxdb"
                : configured.toString().trim();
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

    private static String capitalize(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
