/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.delegate;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.DeleteAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Deletes a received message ({@code azure-storage-queue-delete}); use as {@code
 * operaton:delegateExpression="${azureStorageQueueDelete}"} or {@code operaton:class}. It takes the parameters of {@link
 * DeleteAction}; it writes no variable. A message or pop receipt the service no longer knows fails the step.
 */
public class QueueDeleteDelegate extends AbstractQueueDelegate {

    private static final List<String> PARAMETERS = parameters0();

    /** Finds the connections through the engine that runs the task. */
    public QueueDeleteDelegate() {
        super(null);
    }

    public QueueDeleteDelegate(QueueConnectionRegistry registry) {
        super(require(registry));
    }

    private static List<String> parameters0() {
        List<String> names = new ArrayList<>(DeleteAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    String id() {
        return DeleteAction.ID;
    }

    @Override
    List<String> parameters() {
        return PARAMETERS;
    }

    @Override
    void run(
            DelegateExecution execution,
            QueueConnectionRegistry connections,
            Map<String, Object> parameters,
            String prefix,
            ProcessEngineConfigurationImpl configuration) {
        DeleteAction.execute(connections, parameters, false);
    }
}
