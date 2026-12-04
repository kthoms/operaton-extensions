/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

/** A failure of the AWS SQS and SNS connector: invalid configuration, an unknown connection or a failed AWS call. */
public class AwsSqsSnsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AwsSqsSnsException(String message) {
        super(message);
    }

    public AwsSqsSnsException(String message, Throwable cause) {
        super(message, cause);
    }
}
