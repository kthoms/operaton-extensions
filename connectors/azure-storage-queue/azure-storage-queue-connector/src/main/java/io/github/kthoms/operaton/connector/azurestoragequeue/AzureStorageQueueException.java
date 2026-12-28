/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

/**
 * A configuration or connection problem of the Azure Queue Storage connector: an invalid connection, an unknown
 * connection name, a queue that does not exist, a failed call. Unchecked: it reaches the engine as a failed job. The
 * message never carries a credential, a message body or an answer of the service; client library exceptions are not
 * chained because their messages quote the request URL and the service's error body.
 */
public class AzureStorageQueueException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AzureStorageQueueException(String message) {
        super(message);
    }

    public AzureStorageQueueException(String message, Throwable cause) {
        super(message, cause);
    }
}
