/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.delegate;

import io.github.kthoms.operaton.connector.salesforce.SalesforceClient;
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
 * engine and reads back as the same {@code String}. An operation that changes Salesforce ({@code create},
 * {@code update}, {@code upsert}, {@code delete}) echoes a record id of up to 18 characters: with a
 * string-variable-limit below 18 it is refused before the call on an engine without a JSON serializer,
 * because a failure to store the result after the change would make every retry repeat it.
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
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object org = parameters.get("org");
        int limit = orgs.org(org == null ? null : org.toString()).stringVariableLimit();
        // the operation is resolved by the client's own parser (whitespace is ignored there too)
        int writeResultLength = SalesforceClient.writeResultLength(parameters);
        if (writeResultLength > limit) {
            // a changing operation whose result texts may not fit a string variable: find out that the
            // engine cannot store them now, not after Salesforce applied the change, because the job retry
            // would repeat the change
            LongText.requireStorable(
                    configuration,
                    SalesforceClient.operationId(parameters),
                    "the result holds a text of " + writeResultLength
                            + " characters and the string-variable-limit is only " + limit,
                    writeResultLength);
        }
        Map<String, Object> result = orgs.execute(parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "salesforce"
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
