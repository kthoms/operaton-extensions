/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.delegate;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the Keycloak Admin delegates, the {@link JavaDelegate} alternative to the connectors. They take the
 * same parameters as the connector of the same name, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}), and write the response parameters as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code keycloak}, so {@code keycloakUserId}, {@code keycloakFound},
 * ...). Every text passes through {@link LongText}: a text longer than the registry's {@code
 * string-variable-limit} (default 2000) is stored as a JSON object value that reads back as the same {@code
 * String}, which needs Spin JSON in the engine. An operation whose repeat does not end where the first call
 * ended (creating a user, sending the actions email, deleting a user) is refused before the call when a user id
 * might not fit the limit and the engine has no JSON serializer, because a failure to store the result after
 * Keycloak carried the operation out would make every job retry repeat it.
 *
 * <p>Unlike the connectors, delegates do not reject unknown names: they read <em>all</em> local variables of
 * the task, which include what the engine adds (in a multi-instance activity {@code loopCounter}, {@code
 * nrOfInstances}, ... and the loop's element variable). Names that look like credentials, endpoints or the
 * realm ({@code token}, {@code password}, {@code url}, {@code realm}, ...) still fail the call, as for the
 * connectors.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the connections through the engine that runs the task. A failure that {@code bpmnErrorOn}
 * selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractKeycloakAdminDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final KeycloakAdminAction action;
    private final KeycloakAdminRegistry registry;

    protected AbstractKeycloakAdminDelegate(KeycloakAdminAction action, KeycloakAdminRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        Object configured = parameters.remove(RESULT_PREFIX);
        KeycloakAdminRegistry connections = registry != null ? registry : KeycloakAdminRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.repeatsEffect() && KeycloakAdminAction.LONGEST_USER_ID > limit) {
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the result holds a user id of up to " + KeycloakAdminAction.LONGEST_USER_ID
                            + " characters and the string-variable-limit is only " + limit,
                    KeycloakAdminAction.LONGEST_USER_ID);
        }
        Map<String, Object> result = action.execute(connections, parameters, false);
        String prefix = configured == null || configured.toString().isBlank()
                ? "keycloak"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            execution.setVariable(
                    variableName(prefix, entry.getKey()), LongText.value(entry.getValue(), limit, configuration));
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
