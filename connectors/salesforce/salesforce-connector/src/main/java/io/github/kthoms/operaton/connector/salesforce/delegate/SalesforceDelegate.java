/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.delegate;

import io.github.kthoms.operaton.connector.salesforce.SalesforceRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code salesforce} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code salesforce}): {@code salesforceOk}, {@code
 * salesforceId}, {@code salesforceCreated}, {@code salesforceRecordJson}, {@code
 * salesforceRecordsJson}, {@code salesforceRecordCount} and so on, per operation as documented in
 * the README.
 *
 * <p>Lists and maps of the result ({@code record}, {@code records}) are not stored as variables (an
 * untyped map would be stored Java-serialized, a binary value that REST clients and Cockpit cannot
 * read): use the {@code ...Json} variants. Every value passes through {@link LongText}: a text longer than the org's {@code
 * string-variable-limit} (default 2000) is stored as a JSON object value, which needs Spin JSON in the
 * engine and reads back as the same {@code String}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the orgs through the engine that runs the task.
 */
public class SalesforceDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final SalesforceRegistry registry;

    /** Finds the orgs through the engine that runs the task. */
    public SalesforceDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SalesforceDelegate(SalesforceRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        SalesforceRegistry orgs = registry != null ? registry : SalesforceRegistry.current();
        Map<String, Object> result = orgs.execute(parameters, false);
        Object org = parameters.get("org");
        int limit = orgs.org(org == null ? null : org.toString()).stringVariableLimit();

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "salesforce"
                : configured.toString().trim();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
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
