/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.delegate;

import io.github.kthoms.operaton.connector.mcp.McpException;
import io.github.kthoms.operaton.connector.mcp.McpOperation;
import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import io.github.kthoms.operaton.connector.mcp.McpService;
import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * JavaDelegate alternative to the {@code mcp} connector, for engines without Connect. Inputs are injected
 * fields ({@code <operaton:field name="tool">}) with the same names as the connector inputs. The main result
 * goes to {@code resultVariable} (required): the text of {@code callTool}, {@code readResource} and
 * {@code getPrompt}, the JSON listing of the list operations. The other outputs go to
 * {@code <resultVariable>IsError}, {@code <resultVariable>Content}, {@code <resultVariable>StructuredContent},
 * {@code <resultVariable>Names}, {@code <resultVariable>Count}, and so on (the output name capitalized).
 *
 * <p>A text longer than the {@code string-variable-limit} of the {@link McpPlugin} (default 2000: a string variable is
 * stored in at most 2000 characters on Oracle and 4000 on the other databases) is stored as a JSON object value that
 * reads back as the same {@code String}; that needs Spin JSON in the engine. A {@code callTool} may change something
 * on the server and an answer can be as long as {@code max-result-chars}, so with a {@code max-result-chars} above the
 * limit the delegate refuses before the call when the engine has no JSON serializer: a failure to store the answer
 * after the tool ran would make every job retry run the tool again. Lower {@code max-result-chars} to the limit to
 * keep a larger answer from being stored as an object value (the text is then cut and {@code truncated} is true).
 *
 * <p>Use it with {@code operaton:class}: the engine then creates an instance per call. Do not register
 * it as a shared Spring bean, injected fields are per instance.
 */
public class McpDelegate implements JavaDelegate {

    protected Expression operation;
    protected Expression connection;
    protected Expression url;
    protected Expression transport;
    protected Expression tool;
    protected Expression arguments;
    protected Expression uri;
    protected Expression prompt;
    protected Expression headers;
    protected Expression onToolError;
    protected Expression errorVariablePrefix;
    protected Expression resultVariable;

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(McpOperation.OPERATION, operation);
        fields.put(McpOperation.CONNECTION, connection);
        fields.put(McpOperation.URL, url);
        fields.put(McpOperation.TRANSPORT, transport);
        fields.put(McpOperation.TOOL, tool);
        fields.put(McpOperation.ARGUMENTS, arguments);
        fields.put(McpOperation.URI, uri);
        fields.put(McpOperation.PROMPT, prompt);
        fields.put(McpOperation.HEADERS, headers);
        fields.put(McpOperation.ON_TOOL_ERROR, onToolError);
        fields.put(McpOperation.ERROR_VARIABLE_PREFIX, errorVariablePrefix);
        fields.put(McpOperation.RESULT_VARIABLE, resultVariable);

        Map<String, Object> inputs = new LinkedHashMap<>();
        fields.forEach((name, expression) -> {
            if (expression != null) {
                Object value = expression.getValue(execution);
                if (value != null) {
                    inputs.put(name, value);
                }
            }
        });
        Object target = inputs.get(McpOperation.RESULT_VARIABLE);
        if (!(target instanceof String name) || name.isBlank()) {
            throw new McpException("McpDelegate on activity '" + execution.getCurrentActivityId()
                    + "' needs the field resultVariable");
        }
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) execution.getProcessEngine().getProcessEngineConfiguration();
        McpOperation selected = McpOperation.from(inputs.get(McpOperation.OPERATION));
        McpService service = McpPlugin.serviceOf(configuration);
        int limit = service.stringVariableLimit();
        if (selected == McpOperation.CALL_TOOL && service.maxResultChars() > limit) {
            LongText.requireStorable(
                    configuration,
                    selected.id(),
                    "the answer may hold a text of up to " + service.maxResultChars()
                            + " characters (max-result-chars) and the string-variable-limit is only " + limit
                            + " (or lower max-result-chars to at most " + limit + ")",
                    service.maxResultChars());
        }
        Map<String, Object> outputs = selected.execute(inputs, service, execution);
        String prefix = name.trim();
        // the operations that have a text report it; the list operations report their listing
        String primary = outputs.containsKey(McpOperation.TEXT)
                ? McpOperation.TEXT
                : outputs.containsKey(McpOperation.TOOLS)
                        ? McpOperation.TOOLS
                        : outputs.containsKey(McpOperation.RESOURCES) ? McpOperation.RESOURCES : McpOperation.PROMPTS;
        execution.setVariable(prefix, LongText.value(outputs.get(primary), limit, configuration));
        outputs.forEach((output, value) -> {
            if (!output.equals(primary)) {
                execution.setVariable(
                        prefix + Character.toUpperCase(output.charAt(0)) + output.substring(1),
                        LongText.value(value, limit, configuration));
            }
        });
    }
}
