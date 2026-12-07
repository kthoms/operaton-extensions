/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.delegate;

import io.github.kthoms.operaton.connector.ssh.SshServerRegistry;
import io.github.kthoms.operaton.connector.ssh.internal.SshExecAction;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Runs one command on a configured SSH server: the {@link JavaDelegate} alternative to the {@code
 * ssh-exec} connector. It takes the same parameters, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and writes the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code ssh}: {@code sshExitCode},
 * {@code sshSuccess}, {@code sshStdout}, {@code sshStderr}, {@code sshDurationMillis}, {@code
 * sshServer}).
 *
 * <p>With {@code onExitFailure=bpmn-error} the variables are written before the BPMN error is
 * thrown, so the error path can read the exit code and stderr. With {@code fail} the task fails and
 * nothing is written.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the servers through the engine that runs the task.
 */
public class SshExecDelegate implements JavaDelegate {

    private final SshServerRegistry registry;

    /** Finds the servers through the engine that runs the task. */
    public SshExecDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SshExecDelegate(SshServerRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        Object prefixValue = parameters.remove("resultPrefix");
        String prefix = prefixValue == null || prefixValue.toString().isBlank() ? "ssh" : prefixValue.toString();
        SshExecAction.Outcome outcome = registry != null
                ? SshExecAction.execute(registry, parameters, false)
                : SshExecAction.execute(parameters, false);
        for (Map.Entry<String, Object> entry : outcome.result().entrySet()) {
            execution.setVariable(variableName(prefix, entry.getKey()), entry.getValue());
        }
        outcome.raiseIfUnsuccessful();
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
