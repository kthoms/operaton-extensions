/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.delegate;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;

/** Creates a SAS URL ({@code azure-blob-sas}). Parameters and results: see {@link AbstractAzureBlobDelegate} and the README. */
public class AzureBlobSasDelegate extends AbstractAzureBlobDelegate {

    /** Finds the stores through the engine that runs the task. */
    public AzureBlobSasDelegate() {
        super(AzureBlobAction.SAS, null);
    }

    public AzureBlobSasDelegate(AzureBlobStoreRegistry registry) {
        super(AzureBlobAction.SAS, registry);
    }
}
