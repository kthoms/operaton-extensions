/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

/**
 * A message could not be delivered to Pulsar (error, interruption or timeout waiting for the acknowledgement). After a
 * timeout the message may still have been persisted: delivery is at-least-once.
 */
public class PulsarDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PulsarDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
