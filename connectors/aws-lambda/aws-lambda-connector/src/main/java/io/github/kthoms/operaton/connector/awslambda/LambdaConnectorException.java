/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an invocation or of the configuration that is not a function error:
 * unknown function, denied access, throttling, transport failure, invalid parameters. A function
 * error (the function ran and failed) is a BPMN error instead, see the README. The message names
 * the connection and function; credentials never appear in it.
 */
public class LambdaConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public LambdaConnectorException(String message) {
        super(message);
    }

    public LambdaConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
