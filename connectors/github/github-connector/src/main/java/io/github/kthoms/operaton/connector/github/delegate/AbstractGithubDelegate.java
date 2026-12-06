/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the GitHub delegates, the {@link JavaDelegate} alternative to the connectors. They take
 * the same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code github}, so {@code
 * githubNumber}, {@code githubHtmlUrl}, ...). Only text, number and boolean results become
 * variables; lists are available as their {@code ...Json} text.
 *
 * <p>Unlike the connectors, delegates do not reject unknown names: they read <em>all</em> local variables of
 * the task, which include what the engine adds (in a multi-instance activity {@code loopCounter}, {@code
 * nrOfInstances}, ... and the loop's element variable). Names that look like credentials or endpoints
 * ({@code token}, {@code url}, {@code password}, ...) still fail the call, as for the connectors.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the accounts through the engine that runs the task. A failure that
 * {@code bpmnErrorOn} selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractGithubDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final GithubAction action;
    private final GithubAccountRegistry registry;

    protected AbstractGithubDelegate(GithubAction action, GithubAccountRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        // the only delegate-only parameter; every other unknown name fails the call
        Object configured = parameters.remove(RESULT_PREFIX);
        Map<String, Object> result =
                registry != null ? action.executeLenient(registry, parameters) : action.executeLenient(parameters);
        String prefix = configured == null || configured.toString().isBlank()
                ? "github"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(variableName(prefix, entry.getKey()), value);
            }
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
