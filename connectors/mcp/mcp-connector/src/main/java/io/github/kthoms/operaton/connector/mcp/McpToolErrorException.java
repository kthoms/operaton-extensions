/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import java.util.Map;

/**
 * The tool ran and reported a failure ({@code isError=true} in its result). The connector and the delegate
 * turn it into a BPMN error with {@link #ERROR_CODE} unless {@code onToolError} says otherwise.
 */
public class McpToolErrorException extends McpException {

    private static final long serialVersionUID = 1L;

    /** The BPMN error code. */
    public static final String ERROR_CODE = "MCP_TOOL_ERROR";

    private final String toolName;
    private final String errorText;
    private final transient Map<String, Object> outputs;

    public McpToolErrorException(String toolName, String errorText, Map<String, Object> outputs) {
        super("The MCP tool '" + toolName + "' reported an error" + (errorText == null ? "" : ": " + errorText));
        this.toolName = toolName;
        this.errorText = errorText;
        this.outputs = Map.copyOf(outputs);
    }

    public String toolName() {
        return toolName;
    }

    /** The text of the error result, or null. */
    public String errorText() {
        return errorText;
    }

    /** What the operation would have returned, see {@link McpOperation}. */
    public Map<String, Object> outputs() {
        return outputs;
    }
}
