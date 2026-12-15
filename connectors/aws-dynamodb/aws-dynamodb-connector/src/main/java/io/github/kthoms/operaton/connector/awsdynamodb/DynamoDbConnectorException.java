/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a DynamoDB operation or of its configuration. The message names the
 * operation, table and the AWS error code; credentials never appear in it.
 */
public class DynamoDbConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public DynamoDbConnectorException(String message) {
        super(message);
    }

    public DynamoDbConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
