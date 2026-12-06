/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.delegate;

import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the Jira delegates, the {@link JavaDelegate} alternative to the connectors. They take
 * the same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code jira}, so {@code
 * jiraIssueKey}, {@code jiraStatus}, ...). Only text, number and boolean results become variables;
 * lists are available as their {@code ...Json} text.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the instances through the engine that runs the task. A failure
 * that {@code bpmnErrorOn} selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractJiraDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final JiraAction action;
    private final JiraInstanceRegistry registry;

    protected AbstractJiraDelegate(JiraAction action, JiraInstanceRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        Map<String, Object> result =
                action.execute(registry != null ? registry : JiraInstanceRegistry.current(), parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "jira"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        prefix
                                + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                                + entry.getKey().substring(1),
                        value);
            }
        }
    }
}
