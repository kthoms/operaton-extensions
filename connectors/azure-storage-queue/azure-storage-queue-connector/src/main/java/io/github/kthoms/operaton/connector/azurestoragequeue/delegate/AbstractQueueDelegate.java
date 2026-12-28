/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.delegate;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.EngineContext;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Params;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Base of the delegates: reads the parameters of the operation from the <em>input parameters</em> of the service task
 * (local variables of the activity), leaves every other local variable alone except for refusing the names of
 * credentials and endpoints, and writes the results as process variables named {@code <resultPrefix><Name>}, the prefix
 * being the parameter {@code resultPrefix} (default {@code queue}). Stateless and therefore safe as a singleton bean or
 * when instantiated per class name; the no-argument constructor finds the connections through the engine that runs the
 * task.
 */
abstract class AbstractQueueDelegate implements JavaDelegate {

    static final String RESULT_PREFIX = "resultPrefix";
    static final String DEFAULT_PREFIX = "queue";

    private final QueueConnectionRegistry registry;

    AbstractQueueDelegate(QueueConnectionRegistry registry) {
        this.registry = registry;
    }

    /** The id of the operation, for messages. */
    abstract String id();

    /** The parameter names of the operation. */
    abstract List<String> parameters();

    /** Runs the operation. */
    abstract void run(
            DelegateExecution execution,
            QueueConnectionRegistry connections,
            Map<String, Object> parameters,
            String prefix,
            ProcessEngineConfigurationImpl configuration);

    @Override
    public final void execute(DelegateExecution execution) {
        Params.refuseCredentialNames(id(), execution.getVariableNamesLocal());
        Map<String, Object> parameters = new HashMap<>();
        for (String name : parameters()) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        QueueConnectionRegistry connections = registry != null ? registry : QueueConnectionRegistry.current();
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
        run(
                execution,
                connections,
                parameters,
                prefix,
                EngineContext.configuration(
                        "No process engine configuration: the delegate must run inside a process engine command"));
    }

    static QueueConnectionRegistry require(QueueConnectionRegistry registry) {
        return Objects.requireNonNull(registry, "registry");
    }
}
