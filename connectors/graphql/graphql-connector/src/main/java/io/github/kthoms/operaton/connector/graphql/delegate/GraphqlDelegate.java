/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.delegate;

import io.github.kthoms.operaton.connector.graphql.GraphqlClient;
import io.github.kthoms.operaton.connector.graphql.GraphqlRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link JavaDelegate} alternative to the {@code graphql} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables. A local variable named like a credential or an endpoint ({@code token},
 * {@code password}, {@code url}, {@code headers}, ...) fails the task, as in the other connectors of this
 * repository; any other local variable the connector does not know is ignored. It writes the results as process variables named {@code <resultPrefix><Name>} (default
 * prefix {@code graphql}): {@code graphqlStatus}, {@code graphqlHasErrors}, {@code graphqlDataJson},
 * {@code graphqlErrorsJson}, {@code graphqlResult} (only when the result is a scalar), {@code graphqlResultJson}, and one {@code
 * graphql<Name>} per entry of {@code mappings} (a text, number or boolean as such, an object or
 * array as its JSON text).
 *
 * <p>Objects and lists of the result ({@code data}, {@code errors}, {@code result}) are
 * not stored as variables (an untyped map would be stored Java-serialized, a binary value that REST
 * clients and Cockpit cannot read): use the {@code ...Json} variants. Every text passes through
 * {@link LongText}: a text longer than the endpoint's {@code string-variable-limit} (default 2000) is
 * stored as a JSON object value, which needs Spin JSON in the engine and reads back as the same
 * {@code String}. A mutation changes the remote system, and its answer is only known after it did:
 * for a document that contains the word {@code mutation} the delegate therefore checks
 * <em>before</em> the call that the engine has such a serializer, and fails without calling when it
 * has none, because a failure after the remote system applied the change would make every job retry
 * repeat it. A query is repeated safely, so it is not checked beforehand.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the endpoints through the engine that runs the task.
 */
public class GraphqlDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private static final Logger LOG = LoggerFactory.getLogger(GraphqlDelegate.class);

    private final GraphqlRegistry registry;

    /** Finds the endpoints through the engine that runs the task. */
    public GraphqlDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public GraphqlDelegate(GraphqlRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        // all local variables go in: the call reads only the names it knows and refuses a local variable named
        // like a credential or an endpoint, whatever the modeller set it for
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        GraphqlRegistry endpoints = registry != null ? registry : GraphqlRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        boolean mutation = GraphqlClient.mayMutate(parameters.get("query"));
        if (mutation) {
            // the answer text may be longer than the string-variable-limit, and a mutation was applied by then:
            // find out that the engine cannot store it now, not after the call, because the job retry would
            // repeat the change
            LongText.requireStorable(
                    configuration,
                    "the result of a call that may contain a mutation if it is longer than the string-variable-limit"
                            + " (checked before the call, because a mutation changes the remote system and a retry"
                            + " would repeat the change)");
        }
        // read before the call: after a confirmed mutation nothing may fail on a registry lookup
        Object endpoint = parameters.get("endpoint");
        int limit = endpoints
                .endpoint(endpoint == null ? null : endpoint.toString())
                .stringVariableLimit();
        Map<String, Object> result = endpoints.execute(parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "graphql"
                : configured.toString().trim();
        // ERR-9: after the call of a mutation succeeded a failure to store a result must not fail the job (a retry
        // would repeat the change): the variable stays unset and a WARN names it (never its value)
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getKey().equals("mappedJson")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> mapped = (Map<String, Object>) entry.getValue();
                mapped.forEach((name, value) -> store(
                        execution,
                        mutation,
                        endpoint,
                        result,
                        variableName(prefix, name),
                        value,
                        limit,
                        configuration));
                continue;
            }
            if (entry.getValue() instanceof Map || entry.getValue() instanceof Iterable) {
                continue;
            }
            store(
                    execution,
                    mutation,
                    endpoint,
                    result,
                    variableName(prefix, entry.getKey()),
                    entry.getValue(),
                    limit,
                    configuration);
        }
    }

    private static void store(
            DelegateExecution execution,
            boolean mutation,
            Object endpoint,
            Map<String, Object> result,
            String variable,
            Object value,
            int limit,
            ProcessEngineConfigurationImpl configuration) {
        try {
            execution.setVariable(variable, LongText.value(value, limit, configuration));
        } catch (RuntimeException e) {
            if (!mutation) {
                throw e;
            }
            LOG.warn(
                    "GraphQL endpoint '{}' answered HTTP {} to a call that may contain a mutation; variable '{}' could"
                            + " not be stored (exception {}, details at DEBUG) and is left unset, the task completes (a retry would repeat the"
                            + " change)",
                    endpoint == null ? "(default)" : endpoint,
                    result.get("status"),
                    variable,
                    e.getClass().getName());
            // the cause may quote a value: DEBUG only
            LOG.debug("cause of the unset variable '{}'", variable, e);
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
