/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

/**
 * A failure of the Amazon Kinesis connector: invalid configuration, an unknown connection or a failed AWS call. The
 * message never contains process data, record contents or the text of an AWS error message: it names the AWS error code
 * and the HTTP status only.
 */
public class AwsKinesisException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AwsKinesisException(String message) {
        super(message);
    }

    public AwsKinesisException(String message, Throwable cause) {
        super(message, cause);
    }
}
