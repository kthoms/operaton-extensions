/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One Azurite (blob service only) container shared by all tests of the JVM. Its endpoint and the
 * well-known development account are also published as the system properties {@code
 * azureblob.test.endpoint}, {@code azureblob.test.account} and {@code azureblob.test.key}, which
 * the engine configuration reads.
 */
final class AzuriteSupport {

    static final String IMAGE = "mcr.microsoft.com/azure-storage/azurite:3.38.0";
    static final String ACCOUNT = "devstoreaccount1";
    static final String KEY =
            "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==";

    /** Starts the blob service only: the default command also starts queue and table. */
    private static final class BlobOnlyAzurite extends AzuriteContainer {
        BlobOnlyAzurite() {
            super(IMAGE);
        }

        @Override
        protected void configure() {
            super.configure();
            setCommand("azurite-blob", "--blobHost", "0.0.0.0", "--location", "/data", "--skipApiVersionCheck");
            waitingFor(Wait.forLogMessage(".*Azurite Blob service successfully listens on.*", 1));
            withTmpFs(Map.of("/data", "rw"));
        }
    }

    static final AzuriteContainer CONTAINER = new BlobOnlyAzurite();

    static {
        CONTAINER.start();
        System.setProperty("azureblob.test.endpoint", endpoint());
        System.setProperty("azureblob.test.account", ACCOUNT);
        System.setProperty("azureblob.test.key", KEY);
    }

    private AzuriteSupport() {}

    /** Forces the class initialisation (starts the container). */
    static void ensureStarted() {
        // the static initializer did the work
    }

    /** The blob endpoint including the account path (Azurite addresses accounts by path). */
    static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(10000) + "/" + ACCOUNT;
    }

    static String connectionString() {
        return "DefaultEndpointsProtocol=http;AccountName=" + ACCOUNT + ";AccountKey=" + KEY + ";BlobEndpoint="
                + endpoint() + ";";
    }

    static AzureBlobStoreConfig storeConfig(String container) {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setEndpoint(endpoint());
        config.setAccountName(ACCOUNT);
        config.setAccountKey(KEY);
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        return config;
    }

    /** Creates a container with a unique name and returns the name. */
    static String newContainer() {
        String name = "test-" + UUID.randomUUID().toString().substring(0, 8);
        admin().createBlobContainer(name);
        return name;
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    static BlobServiceClient admin() {
        return new BlobServiceClientBuilder()
                .connectionString(connectionString())
                .buildClient();
    }

    static BlobContainerClient adminContainer(String container) {
        return admin().getBlobContainerClient(container);
    }
}
