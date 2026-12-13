/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import io.github.kthoms.operaton.connector.github.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the GitHub delegates, the {@link JavaDelegate} alternative to the connectors. They take
 * the same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code github}, so {@code
 * githubNumber}, {@code githubHtmlUrl}, ...). Only text, number and boolean results become
 * variables; lists are available as their {@code ...Json} text. A text longer than the registry's {@code
 * string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on Oracle and
 * 4000 on the other databases) is stored as a JSON object value that reads back as the same {@code String};
 * that needs Spin JSON in the engine. An operation that creates something on GitHub (an issue, a comment, a
 * pull request, a release, a workflow run) is refused before the call when its result might exceed the limit
 * and the engine has no JSON serializer, because a failure to store the result after GitHub created it would
 * make every job retry create it again. Adding labels is repeatable and is not refused: its {@code labelsJson}
 * can be longer than any limit, and without Spin it fails after the labels were added, which a retry repeats
 * harmlessly.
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

    /**
     * An upper bound of the longest text a creating operation returns: the URL of the created object (owner
     * at most 39, repository at most 100 characters), a tag name or a SHA.
     */
    private static final int LONGEST_CREATE_RESULT = 512;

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
        GithubAccountRegistry accounts = registry != null ? registry : GithubAccountRegistry.current();
        int limit = accounts.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.createsOnGithub()) {
            int longest = LONGEST_CREATE_RESULT + echoedLength(parameters);
            if (longest > limit) {
                LongText.requireStorable(
                        configuration,
                        action.id(),
                        "the result holds texts of up to " + longest
                                + " characters and the string-variable-limit is only " + limit,
                        longest);
            }
        }
        Map<String, Object> result = action.executeLenient(accounts, parameters);
        String prefix = configured == null || configured.toString().isBlank()
                ? "github"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
            }
        }
    }

    /** The length of the parameters a creating operation returns as they are: the release's name and tag name. */
    private static int echoedLength(Map<String, Object> parameters) {
        return Math.max(length(parameters.get("name")), length(parameters.get("tagName")));
    }

    private static int length(Object value) {
        return value instanceof CharSequence text ? text.length() : 0;
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
