/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Uploads an object ({@code azure-blob-put}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobPutDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobPutDelegate() {
        super(AzureBlobAction.PUT, null);
    }

    public AzureBlobPutDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.PUT, registry);
    }
}
