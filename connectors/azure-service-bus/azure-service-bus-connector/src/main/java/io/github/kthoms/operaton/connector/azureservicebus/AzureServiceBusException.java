/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

/**
 * A configuration or connection problem of the Azure Service Bus connector: an invalid connection, an unknown
 * connection name, a missing topic or subscription. Unchecked: it reaches the engine as a failed job.
 */
public class AzureServiceBusException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AzureServiceBusException(String message) {
        super(message);
    }

    public AzureServiceBusException(String message, Throwable cause) {
        super(message, cause);
    }
}
