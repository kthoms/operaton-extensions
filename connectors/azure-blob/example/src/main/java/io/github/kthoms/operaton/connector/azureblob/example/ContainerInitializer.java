/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.example;

import com.azure.storage.blob.BlobServiceClientBuilder;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreConfig;
import io.github.kthoms.operaton.connector.azureblob.spring.AzureBlobConnectorProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the container of the {@code documents} store when it does not exist yet. The connector
 * never creates containers: in a real setup they come with the storage account (Bicep, Terraform).
 */
@Component
public class ContainerInitializer implements ApplicationRunner {

    private final AzureBlobConnectorProperties properties;

    public ContainerInitializer(AzureBlobConnectorProperties properties) {
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        AzureBlobStoreConfig documents = properties.getStores().get("documents");
        if (documents == null || documents.getConnectionString() == null || documents.getContainer() == null) {
            throw new IllegalStateException(
                    "The example expects the store 'documents' with a connection-string and a container");
        }
        new BlobServiceClientBuilder()
                .connectionString(documents.getConnectionString())
                .buildClient()
                .createBlobContainerIfNotExists(documents.getContainer());
    }
}
