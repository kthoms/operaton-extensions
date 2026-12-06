/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

/** The remote MCP server answered a request with a JSON-RPC error (unknown tool, invalid arguments, ...). */
public class McpProtocolException extends McpException {

    private static final long serialVersionUID = 1L;

    private final int code;

    public McpProtocolException(int code, String message) {
        super("The MCP server answered with the JSON-RPC error " + code + ": " + message);
        this.code = code;
    }

    /** The JSON-RPC error code, for example -32602 (invalid params) or -32601 (method not found). */
    public int getCode() {
        return code;
    }
}
