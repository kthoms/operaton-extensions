/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an Azure Blob Storage operation or of its configuration. The message names the
 * operation, bucket and key involved; credentials never appear in it.
 */
public class AzureBlobConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public AzureBlobConnectorException(String message) {
        super(message);
    }

    public AzureBlobConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
