/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.delegate;

import io.github.kthoms.operaton.connector.archive.internal.EngineAccess;
import io.github.kthoms.operaton.connector.archive.internal.JsonValues;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveAction;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the archive delegates. The parameters of the operation are the <em>input parameters</em> of the service task
 * (local variables of the activity), with the same names and meaning as for the matching connector; other local
 * variables are left alone. A local variable named like a credential or an endpoint ({@code token}, {@code password},
 * {@code secret}, {@code url}, compared case-insensitively) is refused, because those are configuration, never call
 * input. Every output becomes a local variable of the activity named {@code archive} plus the capitalized output name
 * ({@code archiveEntryCount}); the created archive is {@code archiveFile}; lists are stored as JSON object values
 * (needs Spin JSON); the {@code files} list of an extraction is not stored, use {@code variablePrefix}. Thread-safe:
 * immutable apart from the thread-safe service.
 */
abstract class AbstractArchiveDelegate implements JavaDelegate {

    /** Local variable names that are refused: credentials and endpoints are configuration (CFG-3). */
    static final Set<String> REFUSED_NAMES = Set.of("token", "password", "secret", "url");

    private final ArchiveService service;
    private final ArchiveOperation operation;

    AbstractArchiveDelegate(ArchiveService service, ArchiveOperation operation) {
        this.service = Objects.requireNonNull(service, "service");
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        for (String name : execution.getVariableNamesLocal()) {
            if (REFUSED_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new ArchiveConnectorException(
                        "The %s delegate refuses the local variable '%s': credentials and endpoints are configuration"
                                .formatted(operation.connectorId(), name));
            }
        }
        Map<String, Object> parameters = new HashMap<>();
        for (String name : ArchiveAction.parameters(operation)) {
            if (execution.hasVariableLocal(name)) {
                // typed, so that a file variable keeps its file name; any other value is unwrapped
                TypedValue value = execution.getVariableLocalTyped(name);
                parameters.put(name, value instanceof FileValue ? value : value.getValue());
            }
        }
        check(parameters);
        Map<String, Object> outputs = ArchiveAction.execute(service, operation, parameters, execution);
        ProcessEngineConfigurationImpl configuration = EngineAccess.processEngineConfiguration();
        outputs.forEach((name, value) -> {
            if (name.equals("files")) {
                return;
            }
            String local = name.equals("archive")
                    ? "archiveFile"
                    : "archive" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
            Object stored =
                    value instanceof List<?> list ? JsonValues.json(list, "'" + local + "'", configuration) : value;
            execution.setVariableLocal(local, stored);
        });
    }

    /** Checks the parameters before the operation runs; the default checks nothing. */
    void check(Map<String, Object> parameters) {}
}
