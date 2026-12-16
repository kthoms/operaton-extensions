/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.example;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.kthoms.operaton.connector.gcs.GcsStoreConfig;
import io.github.kthoms.operaton.connector.gcs.spring.GcsConnectorProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the bucket of the {@code documents} store on the emulator when it does not exist yet. The connector
 * never creates buckets: in a real setup they come with the project (Terraform, gcloud).
 */
@Component
public class BucketInitializer implements ApplicationRunner {

    private final GcsConnectorProperties properties;

    public BucketInitializer(GcsConnectorProperties properties) {
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        GcsStoreConfig documents = properties.getStores().get("documents");
        if (documents == null || documents.getEndpoint() == null || documents.getBucket() == null) {
            throw new IllegalStateException("The example expects the store 'documents' with an endpoint and a bucket");
        }
        Storage storage = StorageOptions.newBuilder()
                .setProjectId("example")
                .setHost(documents.getEndpoint())
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
        if (storage.get(documents.getBucket()) == null) {
            storage.create(BucketInfo.of(documents.getBucket()));
        }
    }
}
