/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

/**
 * An MCP call failed: bad configuration or input, a transport problem, an unexpected answer. It is a plain
 * runtime exception, so a failing service task raises an incident (and is retried like any other failing
 * job). A tool that reports its own failure on purpose ({@code isError}) is a {@link McpToolErrorException}
 * instead.
 */
public class McpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public McpException(String message) {
        super(message);
    }

    public McpException(String message, Throwable cause) {
        super(message, cause);
    }
}
