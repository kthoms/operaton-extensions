/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.delegate;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceClient;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceRegistry;
import io.github.kthoms.operaton.connector.googleworkspace.internal.LongText;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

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
 * <prefix>File} only, not additionally as bytes. A text over the registry's string-variable-limit
 * (default 2000 characters, the text column on Oracle; typically a {@code ...Json} result) is stored as an object value in the JSON data format,
 * which needs Spin JSON in the engine; without it the task fails with an explanation. A changing
 * operation (append, update, upload, create-folder, share, send) whose result may hold a text over
 * the limit (a limit below 256, or a long name, address or range) is refused <em>before</em> the call
 * without Spin, because a failure to store the result after Google applied the change would make the
 * job retry repeat it.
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
        int limit = accounts.stringVariableLimit();
        // the operation is resolved by the client's own parser, so padding or case is no bypass
        int writeResultLength = GoogleWorkspaceClient.writeResultLength(parameters);
        if (writeResultLength > limit) {
            // a changing operation whose result may not fit a string variable: find out that the engine
            // cannot store it now, not after Google applied the change, because the job retry would
            // repeat the change (a second mail, a second row)
            LongText.requireStorable(
                    (ProcessEngineConfigurationImpl)
                            execution.getProcessEngine().getProcessEngineConfiguration(),
                    parameters.get("operation").toString(),
                    writeResultLength == GoogleWorkspaceClient.UNBOUNDED
                            ? "the result holds a range with a sheet title Google chooses ('range' names no sheet),"
                                    + " whose length is unknown before the call; name the sheet in 'range'"
                                    + " (Sheet1!A1) to write without it"
                            : "the result may hold a text of " + writeResultLength
                                    + " characters and the string-variable-limit is only " + limit,
                    writeResultLength);
        }
        Map<String, Object> result = accounts.execute(parameters, false);
        writeResults(execution, parameters, result, limit);
    }

    /**
     * Converts every result to a storable variable value first and only then writes them, so a text
     * that cannot be stored leaves no partial result. Package-private for the unit test.
     */
    void writeResults(
            DelegateExecution execution,
            Map<String, Object> parameters,
            Map<String, Object> result,
            int stringVariableLimit) {
        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "google"
                : configured.toString().trim();
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) execution.getProcessEngine().getProcessEngineConfiguration();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof Map
                    || entry.getValue() instanceof Iterable
                    || entry.getValue() instanceof byte[]) {
                continue;
            }
            String name = prefix
                    + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + entry.getKey().substring(1);
            variables.put(name, LongText.variableValue(name, entry.getValue(), stringVariableLimit, configuration));
        }
        // converted before the first write, so a text that cannot be stored leaves no partial result
        variables.forEach(execution::setVariable);
    }
}
