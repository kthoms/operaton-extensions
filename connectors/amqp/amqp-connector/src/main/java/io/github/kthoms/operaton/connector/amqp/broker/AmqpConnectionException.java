/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

/** A broker could not be reached or a channel could not be opened. The message never contains credentials. */
public class AmqpConnectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AmqpConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
