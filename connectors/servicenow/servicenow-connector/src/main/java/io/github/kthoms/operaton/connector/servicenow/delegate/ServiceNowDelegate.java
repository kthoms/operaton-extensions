/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.delegate;

import io.github.kthoms.operaton.connector.servicenow.ServiceNowClient;
import io.github.kthoms.operaton.connector.servicenow.ServiceNowRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code servicenow} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code servicenow}): {@code servicenowOk}, {@code
 * servicenowSysId}, {@code servicenowNumber}, {@code servicenowRecordJson}, {@code
 * servicenowRecordsJson}, {@code servicenowRecordCount} and so on, per operation as documented in
 * the README.
 *
 * <p>Lists and maps of the result ({@code record}, {@code records}) are not stored as variables (an
 * untyped map would be stored Java-serialized, a binary value that REST clients and Cockpit cannot
 * read): use the {@code ...Json} variants. Every value passes through {@link LongText}: a text longer than the instance's {@code
 * string-variable-limit} (default 2000) is stored as a JSON object value, which needs Spin JSON in the
 * engine and reads back as the same {@code String}. An operation that changes ServiceNow ({@code create} and
 * {@code update}: the result holds the record; {@code delete}: only when the limit is below the 32
 * characters of the echoed sys_id) is refused before the call on an engine without a JSON serializer,
 * because a failure to store the result after the change would make every retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the instances through the engine that runs the task.
 */
public class ServiceNowDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final ServiceNowRegistry registry;

    /** Finds the instances through the engine that runs the task. */
    public ServiceNowDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public ServiceNowDelegate(ServiceNowRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        ServiceNowRegistry instances = registry != null ? registry : ServiceNowRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Object instanceName = parameters.get("instance");
        ServiceNowClient client = instances.instance(instanceName == null ? null : instanceName.toString());
        int limit = client.stringVariableLimit();
        // the operation is resolved by the client's own parser (whitespace is ignored there too)
        int writeResultLength = ServiceNowClient.writeResultLength(parameters);
        if (writeResultLength > limit) {
            // a changing operation whose result may not fit a string variable: find out that the engine
            // cannot store it now, not after ServiceNow applied the change, because the job retry would
            // repeat the change
            String id = parameters.get("operation").toString().trim();
            LongText.requireStorable(
                    configuration,
                    id,
                    writeResultLength == Integer.MAX_VALUE
                            ? "the result holds the written record, whose length is unknown before the call"
                            : "the result holds a text of " + writeResultLength
                                    + " characters and the string-variable-limit is only " + limit);
        }
        Map<String, Object> result = instances.execute(parameters, false);
        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "servicenow"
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
