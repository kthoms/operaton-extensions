/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;

/** A message could not be sent to Service Bus. The message never contains the payload. */
public class AzureDeliveryException extends AzureServiceBusException {

    private static final long serialVersionUID = 1L;

    public AzureDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
