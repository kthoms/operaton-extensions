/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import io.github.kthoms.operaton.connector.gitlab.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the GitLab delegates, the {@link JavaDelegate} alternative to the connectors. They take
 * the same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code gitlab}, so {@code
 * gitlabIid}, {@code gitlabWebUrl}, ...). Only text, number and boolean results become
 * variables; lists are available as their {@code ...Json} text. A text longer than the registry's {@code
 * string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on Oracle and
 * 4000 on the other databases) is stored as a JSON object value that reads back as the same {@code String};
 * that needs Spin JSON in the engine. An operation that creates something on GitLab (an issue, a comment, a
 * merge request, a pipeline) is refused before the call when its result might exceed the limit
 * and the engine has no JSON serializer, because a failure to store the result after GitLab created it would
 * make every job retry create it again.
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
public abstract class AbstractGitlabDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /**
     * A bound of the longest text a creating operation returns: {@code failedJobsJson} of {@code
     * gitlab-pipeline-run} (at most 10 names of at most 100 characters, with quotes, commas and brackets: 1032), the
     * web URL of the created object (1100 covers a project path of practical length), a state, a ref or a SHA. A
     * URL over it is not detected up front.
     */
    private static final int LONGEST_CREATE_RESULT = 1100;

    private final GitlabAction action;
    private final GitlabAccountRegistry registry;

    protected AbstractGitlabDelegate(GitlabAction action, GitlabAccountRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        // the only delegate-only parameter; the delegate is lenient: other unknown names are tolerated (credential and
        // endpoint names are still refused)
        Object configured = parameters.remove(RESULT_PREFIX);
        GitlabAccountRegistry accounts = registry != null ? registry : GitlabAccountRegistry.current();
        int limit = accounts.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.createsOnGitlab()) {
            int longest = LONGEST_CREATE_RESULT;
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
                ? "gitlab"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
            }
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
