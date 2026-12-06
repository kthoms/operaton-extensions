/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

/** The requested object (or version) does not exist. */
public class AzureBlobNotFoundException extends AzureBlobConnectorException {

    private static final long serialVersionUID = 1L;

    public AzureBlobNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
