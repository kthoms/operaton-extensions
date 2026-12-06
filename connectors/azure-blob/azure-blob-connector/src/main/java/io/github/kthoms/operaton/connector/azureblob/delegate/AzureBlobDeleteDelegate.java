/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Deletes an object ({@code azure-blob-delete}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobDeleteDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobDeleteDelegate() {
        super(AzureBlobAction.DELETE, null);
    }

    public AzureBlobDeleteDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.DELETE, registry);
    }
}
