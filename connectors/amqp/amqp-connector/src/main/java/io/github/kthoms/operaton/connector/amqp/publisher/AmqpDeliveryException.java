/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.publisher;

/**
 * A message was not confirmed by the broker: it was negatively acknowledged, returned as unroutable, the confirm did
 * not arrive in time, or the connection failed. After a timeout the message may still have been delivered: delivery
 * is at-least-once.
 */
public class AmqpDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AmqpDeliveryException(String message) {
        super(message);
    }

    public AmqpDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
