/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

/**
 * A configuration or connection problem of the Azure Event Hubs connector: an invalid connection, an unknown
 * connection name, a missing event hub, consumer group or checkpoint container. Unchecked: it reaches the engine as a
 * failed job.
 */
public class AzureEventHubsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AzureEventHubsException(String message) {
        super(message);
    }

    public AzureEventHubsException(String message, Throwable cause) {
        super(message, cause);
    }
}
