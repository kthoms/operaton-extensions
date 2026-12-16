/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.SftpDownload;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.LongText;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
import io.github.kthoms.operaton.connector.sftp.internal.SftpParams;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the SFTP delegates, the {@link JavaDelegate} alternative to the connectors. They take the
 * same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code sftp}, so {@code sftpPath},
 * {@code sftpSize}, ...). Only text, number and boolean results become variables; lists and maps
 * are available as their {@code ...Json} text. A text longer than the registry's {@code
 * string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on Oracle and
 * 4000 on the other databases) is stored as a JSON object value that reads back as the same {@code String};
 * that needs Spin JSON in the engine. A call that changes the server (put, move, delete, mkdir, and get with
 * {@code deleteAfter}) is refused before the call when the paths it echoes might exceed the limit and the
 * engine has no JSON serializer, because a failure to store the result after the server changed would make
 * every job retry repeat the change.
 *
 * <p>Two parameters exist only for delegates, because a delegate can use typed variables directly:
 * {@code contentVariable} (put: the variable to upload, a file variable keeps its file name) and
 * {@code targetVariable} (get: the file variable that receives the file, default {@code
 * <resultPrefix>Content}).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the servers through the engine that runs the task.
 */
public abstract class AbstractSftpDelegate implements JavaDelegate {

    private final SftpAction action;
    private final SftpServerRegistry registry;

    protected AbstractSftpDelegate(SftpAction action, SftpServerRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        // a delegate reads only the parameters of its operation; other local variables belong to the modeller,
        // except credentials and endpoints, which are refused by name (case-insensitively)
        new SftpParams(action.id(), locals).rejectConnectionSettings();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (action.parameterNames().contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        String contentVariable = text(locals.get("contentVariable"));
        if (contentVariable != null) {
            TypedValue typed = execution.getVariableTyped(contentVariable);
            if (typed == null) {
                throw new SftpConnectorException(action.id() + ": the content variable '" + contentVariable
                        + "' does not exist in " + execution.getId());
            }
            parameters.put("content", typed instanceof FileValue ? typed : typed.getValue());
        }
        SftpServerRegistry servers = registry != null ? registry : SftpServerRegistry.current();
        int limit = servers.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.changesServer(parameters)) {
            int longest = action.longestWriteResult(parameters);
            if (longest > limit) {
                LongText.requireStorable(
                        configuration,
                        action.id(),
                        "the result may hold a text of up to " + longest
                                + " characters and the string-variable-limit is only " + limit,
                        longest);
            }
        }
        Map<String, Object> result = action.execute(servers, parameters);

        String prefix = text(locals.get("resultPrefix")) != null ? text(locals.get("resultPrefix")) : "sftp";
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof SftpDownload download) {
                String target = text(locals.get("targetVariable")) != null
                        ? text(locals.get("targetVariable"))
                        : prefix + "Content";
                execution.setVariable(target, download.getFileValue());
            } else if (value == null
                    || value instanceof CharSequence
                    || value instanceof Number
                    || value instanceof Boolean) {
                execution.setVariable(
                        variableName(prefix, entry.getKey()), LongText.value(value, limit, configuration));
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
