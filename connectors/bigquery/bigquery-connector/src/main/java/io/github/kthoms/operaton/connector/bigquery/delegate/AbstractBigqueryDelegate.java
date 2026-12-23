/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.delegate;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import io.github.kthoms.operaton.connector.bigquery.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the BigQuery delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}), and write the response parameters as process variables named {@code <resultPrefix><Name>}
 * (default prefix {@code bigquery}, so {@code bigqueryRowsJson}, {@code bigqueryJobId}, ...). Only text, number and
 * boolean results become variables; the rows are available as {@code <prefix>RowsJson}. A text longer than the
 * registry's {@code string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on
 * Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same {@code
 * String}; that needs Spin JSON in the engine. A result variable that BigQuery's answer did not fill stays unset.
 *
 * <p>A delegate reads only its own parameters from the local variables and leaves the other local variables alone,
 * except that a local variable named like a credential or an endpoint ({@code token}, {@code password}, {@code url},
 * ...) is refused: those names are configuration.
 * Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor
 * finds the connections through the engine that runs the task.
 */
public abstract class AbstractBigqueryDelegate implements JavaDelegate {

    /**
     * Local variable names that look like credentials or endpoints (compared case-insensitively): those are
     * configuration, never call input, so a delegate refuses them even when the modeller set one for another purpose.
     */
    private static final Set<String> REFUSED = Set.of(
            "token",
            "accesstoken",
            "access_token",
            "apikey",
            "api_key",
            "secret",
            "password",
            "url",
            "baseurl",
            "base_url",
            "endpoint",
            "host",
            "authorization",
            "headers",
            "credentials",
            "credentialsfile",
            "credentials_file",
            "credentialsjson",
            "credentials_json",
            "projectid",
            "project_id",
            "anonymous");

    private final BigqueryAction action;
    private final BigqueryConnectionRegistry registry;

    protected AbstractBigqueryDelegate(BigqueryAction action, BigqueryConnectionRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        refuseCredentialAndEndpointNames(parameters);
        BigqueryConnectionRegistry connections = registry != null ? registry : BigqueryConnectionRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.writes() && limit < 128) {
            // the job id (about 60 characters) and the table name are stored after the data changed in BigQuery
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the result holds job ids and names of up to 128 characters and the string-variable-limit is only "
                            + limit,
                    128);
        }
        Map<String, Object> result =
                action.execute(connections, parameters, CallContext.of(execution, connections.callPasses()), false);

        String prefix =
                text(parameters.get("resultPrefix")) != null ? text(parameters.get("resultPrefix")) : "bigquery";
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
            }
        }
    }

    /** Fails naming the variable (never its value) when a local variable carries a credential or endpoint name. */
    private void refuseCredentialAndEndpointNames(Map<String, Object> parameters) {
        for (String name : parameters.keySet()) {
            if (REFUSED.contains(name.toLowerCase(Locale.ROOT))) {
                throw new BigqueryConnectorException(action.id() + ": local variable '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.bigquery.connections.<name>.*), never call input; select the"
                        + " configuration with 'connection'");
            }
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
