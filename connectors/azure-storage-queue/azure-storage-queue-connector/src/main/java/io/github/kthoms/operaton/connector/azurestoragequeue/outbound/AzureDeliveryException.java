/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;

/** A message could not be sent to Queue Storage. The message never contains the payload. */
public class AzureDeliveryException extends AzureStorageQueueException {

    private static final long serialVersionUID = 1L;

    public AzureDeliveryException(String message) {
        super(message);
    }
}
