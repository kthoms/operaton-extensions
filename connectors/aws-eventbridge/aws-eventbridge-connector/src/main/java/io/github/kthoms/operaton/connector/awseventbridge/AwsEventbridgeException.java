/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

/**
 * A failure of the Amazon EventBridge connector: invalid configuration, invalid call input or a failed AWS call. Its
 * message names the operation and the parameter or setting, never a value passed in and never text from AWS.
 */
public class AwsEventbridgeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AwsEventbridgeException(String message) {
        super(message);
    }

    public AwsEventbridgeException(String message, Throwable cause) {
        super(message, cause);
    }
}
