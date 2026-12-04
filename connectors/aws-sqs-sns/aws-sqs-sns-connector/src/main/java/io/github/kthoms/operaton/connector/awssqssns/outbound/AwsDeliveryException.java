/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsException;

/** A message could not be sent to SQS or SNS. The message never contains the payload. */
public class AwsDeliveryException extends AwsSqsSnsException {

    private static final long serialVersionUID = 1L;

    public AwsDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
