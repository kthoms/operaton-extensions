/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.delegate;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Base of the JavaDelegate alternatives to the connectors. Inputs are injected fields
 * ({@code <operaton:field name="documentId">}) with the same names as the connector inputs. The outputs
 * of the connector are not mapped; the operations that have a result write it to {@code resultVariable}
 * (optional): the number of chunks for an ingest, the matches (a JSON value) for a search.
 *
 * <p>Use the delegates with {@code operaton:class}: the engine then creates an instance per call. Do not
 * register them as shared Spring beans, injected fields are per instance.
 */
public abstract class AbstractVectorStoreDelegate implements JavaDelegate {

    /** The operation this delegate runs. */
    protected abstract VectorStoreOperation operation();

    /** The injected fields of this delegate by input name; a field that was not set is {@code null}. */
    protected abstract Map<String, Expression> fields();

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        fields().forEach((name, expression) -> {
            if (expression != null) {
                Object value = expression.getValue(execution);
                if (value != null) {
                    inputs.put(name, value);
                }
            }
        });
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) execution.getProcessEngine().getProcessEngineConfiguration();
        operation().execute(inputs, VectorStorePlugin.serviceOf(configuration), execution, configuration);
    }
}
