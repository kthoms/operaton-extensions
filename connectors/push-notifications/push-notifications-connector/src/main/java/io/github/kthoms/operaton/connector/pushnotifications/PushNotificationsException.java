/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

/** A failure of the push notification connector: invalid input or configuration, or a failed provider call. */
public class PushNotificationsException extends RuntimeException {

    public PushNotificationsException(String message) {
        super(message);
    }

    public PushNotificationsException(String message, Throwable cause) {
        super(message, cause);
    }
}
