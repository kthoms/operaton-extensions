/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

/** Store configurations for {@code operaton.cfg.xml}, built from the system properties of the test. */
public final class TestStores {

    private TestStores() {}

    /** The default store; its download limit is small so tests can exceed it. */
    public static AzureBlobStoreConfig docs() {
        AzureBlobStoreConfig config = store(System.getProperty("azureblob.test.container"));
        config.setMaxDownloadBytes(1024);
        return config;
    }

    public static AzureBlobStoreConfig other() {
        return store(System.getProperty("azureblob.test.container2"));
    }

    private static AzureBlobStoreConfig store(String container) {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setEndpoint(System.getProperty("azureblob.test.endpoint"));
        config.setAccountName(System.getProperty("azureblob.test.account"));
        config.setAccountKey(System.getProperty("azureblob.test.key"));
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        return config;
    }
}
