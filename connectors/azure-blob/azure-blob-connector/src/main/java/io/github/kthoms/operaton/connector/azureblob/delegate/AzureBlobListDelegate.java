/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Lists objects below a prefix ({@code azure-blob-list}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobListDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobListDelegate() {
        super(AzureBlobAction.LIST, null);
    }

    public AzureBlobListDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.LIST, registry);
    }
}
