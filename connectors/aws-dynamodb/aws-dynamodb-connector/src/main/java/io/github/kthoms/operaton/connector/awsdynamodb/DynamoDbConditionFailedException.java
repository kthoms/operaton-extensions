/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

/**
 * The condition expression of a put, update or delete was not met (the AWS error {@code
 * ConditionalCheckFailedException}). The connectors turn it into a BPMN error when the call sets {@code
 * conditionFailedErrorCode}; without it the task fails like any other failure.
 */
public class DynamoDbConditionFailedException extends DynamoDbConnectorException {

    private static final long serialVersionUID = 1L;

    public DynamoDbConditionFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
