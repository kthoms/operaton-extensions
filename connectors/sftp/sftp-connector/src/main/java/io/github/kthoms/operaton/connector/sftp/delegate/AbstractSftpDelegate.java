/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.delegate;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.SftpDownload;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the SFTP delegates, the {@link JavaDelegate} alternative to the connectors. They take the
 * same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code sftp}, so {@code sftpPath},
 * {@code sftpSize}, ...). Only text, number and boolean results become variables; lists and maps
 * are available as their {@code ...Json} text.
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
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        String contentVariable = text(parameters.get("contentVariable"));
        if (contentVariable != null) {
            TypedValue typed = execution.getVariableTyped(contentVariable);
            if (typed == null) {
                throw new SftpConnectorException(action.id() + ": the content variable '" + contentVariable
                        + "' does not exist in " + execution.getId());
            }
            parameters.put("content", typed instanceof FileValue ? typed : typed.getValue());
        }
        Map<String, Object> result =
                registry != null ? action.execute(registry, parameters) : action.execute(parameters);

        String prefix = text(parameters.get("resultPrefix")) != null ? text(parameters.get("resultPrefix")) : "sftp";
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof SftpDownload download) {
                String target = text(parameters.get("targetVariable")) != null
                        ? text(parameters.get("targetVariable"))
                        : prefix + "Content";
                execution.setVariable(target, download.getFileValue());
            } else if (value == null
                    || value instanceof CharSequence
                    || value instanceof Number
                    || value instanceof Boolean) {
                execution.setVariable(variableName(prefix, entry.getKey()), value);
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
