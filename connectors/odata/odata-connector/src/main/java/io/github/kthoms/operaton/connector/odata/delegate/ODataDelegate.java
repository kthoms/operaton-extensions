/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.delegate;

import io.github.kthoms.operaton.connector.odata.ODataRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code odata} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code odata}): {@code odataStatus}, {@code odataEtag},
 * {@code odataEntityJson}, {@code odataEntitiesJson}, {@code odataCount} and so on, per operation as
 * documented in the README.
 *
 * <p>Lists and maps of the result ({@code entity}, {@code entities}, {@code result}) are not stored
 * as variables (an untyped map would be stored Java-serialized, a binary value that REST clients
 * and Cockpit cannot read): use the {@code ...Json} variants. Every value passes through {@link
 * LongText}: a text longer than the service's {@code string-variable-limit} (default 2000) is
 * stored as a JSON object value, which needs Spin JSON in the engine and reads back as the same
 * {@code String}. For {@code create}, {@code update} and {@code action} the delegate checks
 * <em>before</em> the call that the engine has such a serializer, and fails without calling when it has none:
 * a failure after the remote system applied the change would make every job retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the services through the engine that runs the task.
 */
public class ODataDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The operations that change the remote system and return a text: create, update, action. */
    private static final Set<String> CHANGING_OPERATIONS = Set.of("create", "update", "action");

    private final ODataRegistry registry;

    /** Finds the services through the engine that runs the task. */
    public ODataDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public ODataDelegate(ODataRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        ODataRegistry services = registry != null ? registry : ODataRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object operation = parameters.get("operation");
        if (operation != null && CHANGING_OPERATIONS.contains(operation.toString())) {
            // the result text (entityJson, resultJson) may be longer than the string-variable-limit: find out
            // that the engine cannot store it now, not after the remote system applied the change, because
            // the job retry would repeat the change
            LongText.requireStorable(
                    configuration,
                    "the result of the operation '" + operation
                            + "' if it is longer than the string-variable-limit (checked before the call, because"
                            + " it changes the remote system and a retry would repeat the change)");
        }
        Map<String, Object> result = services.execute(parameters, false);
        Object service = parameters.get("service");
        int limit =
                services.service(service == null ? null : service.toString()).stringVariableLimit();

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "odata"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof Map || entry.getValue() instanceof Iterable) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
    }
}
