/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;

/**
 * Records could not be sent to Kinesis. The message names the AWS error code and never contains the stream name, a
 * partition key or the data (all can be process data, and the message can end up in the engine's history).
 */
public class AwsDeliveryException extends AwsKinesisException {

    private static final long serialVersionUID = 1L;

    public AwsDeliveryException(String message) {
        super(message);
    }

    public AwsDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
