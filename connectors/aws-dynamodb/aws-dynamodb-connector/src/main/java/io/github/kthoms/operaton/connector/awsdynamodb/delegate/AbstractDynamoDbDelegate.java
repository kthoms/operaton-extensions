/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.delegate;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;
import io.github.kthoms.operaton.connector.awsdynamodb.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the DynamoDB delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}) and nothing else: other local variables of the scope are left alone, except
 * that a local variable named like a credential or an endpoint ({@link #REFUSED_NAMES}) is refused, because those
 * belong to the connection configuration. The response parameters become process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code dynamodb}, so {@code dynamodbFound}, {@code dynamodbItemJson},
 * ...). Only text, number and boolean results become variables; maps and lists are available as their {@code
 * ...Json} text. A text longer than the registry's {@code string-variable-limit} (default 2000: a string variable
 * is stored in at most 2000 characters on Oracle and 4000 on the other databases) is stored as a JSON object value
 * that reads back as the same {@code String}; that needs Spin JSON in the engine. An operation that changes
 * DynamoDB and returns an item is refused before the call when the engine has no JSON serializer, because a
 * failure to store the result after DynamoDB applied the change would make every job retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the connections through the engine that runs the task.
 */
public abstract class AbstractDynamoDbDelegate implements JavaDelegate {

    /** Local variable names that are never read as input: credentials and endpoints are configuration. */
    public static final Set<String> REFUSED_NAMES = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "accesskey",
            "secretkey",
            "sessiontoken",
            "profile",
            "endpoint",
            "region");

    /** The largest item DynamoDB stores is 400 KB, so a returned item can be that long. */
    private static final int LONGEST_ITEM_RESULT = 400 * 1024;

    private final DynamoDbAction action;
    private final DynamoDbConnectionRegistry registry;

    protected AbstractDynamoDbDelegate(DynamoDbAction action, DynamoDbConnectionRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (REFUSED_NAMES.contains(local.getKey().toLowerCase(Locale.ROOT))) {
                throw new DynamoDbConnectorException(action.id() + ": the local variable '" + local.getKey()
                        + "' is refused as input: credentials and endpoints are set in the connection configuration");
            }
            if (action.parameterNames().contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        DynamoDbConnectionRegistry connections = registry != null ? registry : DynamoDbConnectionRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (returnsItem(parameters) && LONGEST_ITEM_RESULT > limit) {
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the result holds an item of up to " + LONGEST_ITEM_RESULT
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_ITEM_RESULT);
        }
        Map<String, Object> result = action.execute(connections, parameters);

        Object prefixValue = locals.get("resultPrefix");
        String prefix = prefixValue == null || prefixValue.toString().isBlank() ? "dynamodb" : prefixValue.toString();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
            }
        }
    }

    /** Whether the call, which changes DynamoDB, returns an item that is stored as text afterwards. */
    private boolean returnsItem(Map<String, Object> parameters) {
        switch (action) {
            case PUT:
            case DELETE:
                return Boolean.parseBoolean(
                        String.valueOf(parameters.get("returnOldItem")).trim());
            case UPDATE:
                Object returnValues = parameters.get("returnValues");
                return returnValues != null
                        && !returnValues.toString().isBlank()
                        && !"NONE".equalsIgnoreCase(returnValues.toString().trim());
            default:
                return false;
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
