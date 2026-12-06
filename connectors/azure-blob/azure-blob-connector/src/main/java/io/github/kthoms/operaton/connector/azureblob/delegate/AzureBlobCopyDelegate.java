/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Copies or moves an object ({@code azure-blob-copy}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobCopyDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobCopyDelegate() {
        super(AzureBlobAction.COPY, null);
    }

    public AzureBlobCopyDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.COPY, registry);
    }
}
