/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Downloads an object into a file variable ({@code azure-blob-get}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobGetDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobGetDelegate() {
        super(AzureBlobAction.GET, null);
    }

    public AzureBlobGetDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.GET, registry);
    }
}
