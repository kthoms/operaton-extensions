/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.delegate;

import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.A2aOperation;
import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * JavaDelegate alternative to the {@code a2a} connector, for engines without Connect. Inputs are
 * injected fields ({@code <operaton:field name="message">}) with the same names as the connector inputs.
 * The text result goes to {@code resultVariable} (required); the other outputs to
 * {@code <resultVariable>State}, {@code <resultVariable>TaskId}, {@code <resultVariable>ContextId},
 * {@code <resultVariable>StatusMessage}, {@code <resultVariable>Artifacts} and {@code <resultVariable>Task}.
 *
 * <p>Use it with {@code operaton:class}: the engine then creates an instance per call. Do not register
 * it as a shared Spring bean, injected fields are per instance.
 */
public class A2aDelegate implements JavaDelegate {

    protected Expression operation;
    protected Expression connection;
    protected Expression url;
    protected Expression message;
    protected Expression data;
    protected Expression parts;
    protected Expression contextId;
    protected Expression taskId;
    protected Expression referenceTaskIds;
    protected Expression messageId;
    protected Expression metadata;
    protected Expression acceptedOutputModes;
    protected Expression historyLength;
    protected Expression headers;
    protected Expression waitTimeout;
    protected Expression pollInterval;
    protected Expression onAgentFailure;
    protected Expression errorVariablePrefix;
    protected Expression resultVariable;

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(A2aOperation.OPERATION, operation);
        fields.put(A2aOperation.CONNECTION, connection);
        fields.put(A2aOperation.URL, url);
        fields.put(A2aOperation.MESSAGE, message);
        fields.put(A2aOperation.DATA, data);
        fields.put(A2aOperation.PARTS, parts);
        fields.put(A2aOperation.CONTEXT_ID, contextId);
        fields.put(A2aOperation.TASK_ID, taskId);
        fields.put(A2aOperation.REFERENCE_TASK_IDS, referenceTaskIds);
        fields.put(A2aOperation.MESSAGE_ID, messageId);
        fields.put(A2aOperation.METADATA, metadata);
        fields.put(A2aOperation.ACCEPTED_OUTPUT_MODES, acceptedOutputModes);
        fields.put(A2aOperation.HISTORY_LENGTH, historyLength);
        fields.put(A2aOperation.HEADERS, headers);
        fields.put(A2aOperation.WAIT_TIMEOUT, waitTimeout);
        fields.put(A2aOperation.POLL_INTERVAL, pollInterval);
        fields.put(A2aOperation.ON_AGENT_FAILURE, onAgentFailure);
        fields.put(A2aOperation.ERROR_VARIABLE_PREFIX, errorVariablePrefix);
        fields.put(A2aOperation.RESULT_VARIABLE, resultVariable);

        Map<String, Object> inputs = new LinkedHashMap<>();
        fields.forEach((name, expression) -> {
            if (expression != null) {
                Object value = expression.getValue(execution);
                if (value != null) {
                    inputs.put(name, value);
                }
            }
        });
        Object target = inputs.get(A2aOperation.RESULT_VARIABLE);
        if (!(target instanceof String name) || name.isBlank()) {
            throw new A2aException("A2aDelegate on activity '" + execution.getCurrentActivityId()
                    + "' needs the field resultVariable");
        }
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) execution.getProcessEngine().getProcessEngineConfiguration();
        A2aOperation operation = A2aOperation.from(inputs.get(A2aOperation.OPERATION));
        Map<String, Object> outputs = operation.execute(inputs, A2aPlugin.serviceOf(configuration), execution);
        String prefix = name.trim();
        execution.setVariable(prefix, outputs.get(A2aOperation.TEXT));
        execution.setVariable(prefix + "State", outputs.get(A2aOperation.STATE));
        execution.setVariable(prefix + "TaskId", outputs.get(A2aOperation.TASK_ID));
        execution.setVariable(prefix + "ContextId", outputs.get(A2aOperation.CONTEXT_ID));
        execution.setVariable(prefix + "StatusMessage", outputs.get(A2aOperation.STATUS_MESSAGE));
        execution.setVariable(prefix + "Artifacts", outputs.get(A2aOperation.ARTIFACTS));
        execution.setVariable(prefix + "Task", outputs.get(A2aOperation.TASK));
    }
}
