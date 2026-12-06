/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

/**
 * The object is larger than the allowed download size. Downloads end up in the engine database, so
 * the limit is enforced instead of truncating or silently storing a huge variable.
 */
public class AzureBlobTooLargeException extends AzureBlobConnectorException {

    private static final long serialVersionUID = 1L;

    public AzureBlobTooLargeException(String message) {
        super(message);
    }
}
