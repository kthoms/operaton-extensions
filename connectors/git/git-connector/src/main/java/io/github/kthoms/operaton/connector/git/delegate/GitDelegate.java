/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.delegate;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.internal.GitActions;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import io.github.kthoms.operaton.connector.git.internal.GitParams;
import io.github.kthoms.operaton.connector.git.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Runs one Git operation: the {@link JavaDelegate} alternative to the {@code git-*} connectors. The
 * input parameters come from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}); the delegate reads only the names its operation declares and refuses a
 * local variable named like a credential or an endpoint ({@code token}, {@code password}, {@code
 * secret}, {@code url} and the connector's own settings), whatever it was set for. Two parameters
 * are the delegate's own: {@code operation} (required: {@code clone}, {@code pull}, {@code
 * read-file}, {@code write-file}, {@code commit}, {@code tag}, {@code push}, {@code log} or {@code
 * cleanup}, or the connector id such as {@code git-clone}) and {@code resultPrefix} (default {@code
 * git}). The results are process variables named {@code <resultPrefix><Name>}, for example {@code
 * gitWorkspace} and {@code gitCommitId}.
 *
 * <p>Text longer than the {@code string-variable-limit} (file content, the commit list) is stored as
 * an object value in the JSON data format that reads back as the same string; that needs Spin JSON in
 * the engine. Stateless and therefore safe as a singleton bean or when instantiated per class name.
 * The no-argument constructor finds the repositories through the engine that runs the task.
 */
public class GitDelegate implements JavaDelegate {

    private final GitRepositories registry;

    /** Finds the repositories through the engine that runs the task. */
    public GitDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public GitDelegate(GitRepositories registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        for (String name : execution.getVariableNamesLocal()) {
            if (GitParams.isRefusedName(name)) {
                throw new GitConnectorException(
                        "git: the local variable '" + GitParams.safeName(name)
                                + "' is named like a credential or an endpoint and is refused; the remote, credentials and"
                                + " author are configured per repository (operaton.extensions.connector.git.repositories.<name>)");
            }
        }
        Object operationName = execution.getVariableLocal("operation");
        GitOperation operation = GitOperation.of(operationName == null ? null : operationName.toString())
                .orElseThrow(() ->
                        new GitConnectorException("git: the input parameter 'operation' is required and must be one of "
                                + "clone, pull, read-file, write-file, commit, tag, push, log, cleanup"));
        Map<String, Object> parameters = new HashMap<>();
        for (String name : operation.parameters()) {
            Object value = execution.getVariableLocal(name);
            if (value != null) {
                parameters.put(name, value);
            }
        }
        Object prefixValue = execution.getVariableLocal("resultPrefix");
        String prefix = prefixValue == null || prefixValue.toString().isBlank() ? "git" : prefixValue.toString();
        if (!prefix.matches("[A-Za-z][A-Za-z0-9_]{0,31}")) {
            throw new GitConnectorException("git: the input parameter 'resultPrefix' must be 1 to 32 letters, digits or"
                    + " underscores and start with a letter");
        }
        GitRepositories repositories = registry != null ? registry : GitRepositories.current();
        Map<String, Object> result = GitActions.execute(operation, repositories, parameters, false);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (GitActions.TEXT_RESULTS.contains(entry.getKey()) && value instanceof String text) {
                value = LongText.textValue(text, repositories.stringVariableLimit(), configuration);
            }
            execution.setVariable(variableName(prefix, entry.getKey()), value);
        }
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
