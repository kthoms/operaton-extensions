/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.delegate;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * The {@link JavaDelegate} alternative to the {@code google-workspace} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code google}): {@code googleOk}, {@code googleStatus},
 * {@code googleValuesJson}, {@code googleFileId}, and so on, per operation as documented in the
 * README.
 *
 * <p>Lists and maps of the result are not stored as variables (Java serialization of variables is
 * disabled in the engine by default): use the {@code ...Json} variants, {@code valuesJson}, {@code
 * rowsJson} and {@code filesJson}. A downloaded file is stored as the file variable {@code
 * <prefix>File} only, not additionally as bytes.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the accounts through the engine that runs the task.
 */
public class GoogleWorkspaceDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final GoogleWorkspaceRegistry registry;

    /** Finds the accounts through the engine that runs the task. */
    public GoogleWorkspaceDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public GoogleWorkspaceDelegate(GoogleWorkspaceRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        GoogleWorkspaceRegistry accounts = registry != null ? registry : GoogleWorkspaceRegistry.current();
        Map<String, Object> result = accounts.execute(parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "google"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof Map
                    || entry.getValue() instanceof Iterable
                    || entry.getValue() instanceof byte[]) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    entry.getValue());
        }
    }
}
