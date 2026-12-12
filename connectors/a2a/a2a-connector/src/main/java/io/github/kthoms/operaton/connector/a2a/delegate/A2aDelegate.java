/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.delegate;

import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.A2aOperation;
import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import io.github.kthoms.operaton.connector.a2a.A2aService;
import io.github.kthoms.operaton.connector.a2a.internal.LongText;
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
 * <p>A text longer than the plugin's {@code string-variable-limit} (default 2000: a string variable holds at most 2000
 * characters on Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same
 * {@code String}; that needs Spin JSON in the engine. {@code send} and {@code cancelTask} are refused before the call
 * when {@code max-result-chars} is above the limit and the engine has no JSON serializer, because a failure to store
 * the answer after the agent changed its task would make every job retry repeat the call.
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
        A2aService service = A2aPlugin.serviceOf(configuration);
        int limit = service.stringVariableLimit();
        if (operation != A2aOperation.GET_TASK && service.maxResultChars() > limit) {
            // send and cancelTask change the agent's task: a failure to store the answer afterwards would make the
            // job retry repeat the call. The answer may hold up to max-result-chars characters.
            LongText.requireStorable(
                    configuration,
                    operation.id(),
                    "the answer may hold a text of up to " + service.maxResultChars()
                            + " characters (max-result-chars) and the string-variable-limit is only " + limit
                            + " (or lower max-result-chars to at most " + limit + ")",
                    service.maxResultChars());
        }
        Map<String, Object> outputs = operation.execute(inputs, service, execution);
        String prefix = name.trim();
        execution.setVariable(prefix, LongText.value(outputs.get(A2aOperation.TEXT), limit, configuration));
        execution.setVariable(prefix + "State", outputs.get(A2aOperation.STATE));
        execution.setVariable(
                prefix + "TaskId", LongText.value(outputs.get(A2aOperation.TASK_ID), limit, configuration));
        execution.setVariable(
                prefix + "ContextId", LongText.value(outputs.get(A2aOperation.CONTEXT_ID), limit, configuration));
        execution.setVariable(
                prefix + "StatusMessage",
                LongText.value(outputs.get(A2aOperation.STATUS_MESSAGE), limit, configuration));
        execution.setVariable(
                prefix + "Artifacts", LongText.value(outputs.get(A2aOperation.ARTIFACTS), limit, configuration));
        execution.setVariable(prefix + "Task", LongText.value(outputs.get(A2aOperation.TASK), limit, configuration));
    }
}
