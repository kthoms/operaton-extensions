/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

/** Store configurations for {@code operaton.cfg.xml}, built from the system properties of the test. */
public final class TestStores {

    private TestStores() {}

    /** The default store; its download limit is small so tests can exceed it. */
    public static GcsStoreConfig docs() {
        GcsStoreConfig config = store(System.getProperty("gcs.test.bucket"));
        config.setMaxDownloadBytes(1024);
        return config;
    }

    public static GcsStoreConfig other() {
        return store(System.getProperty("gcs.test.bucket2"));
    }

    private static GcsStoreConfig store(String bucket) {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setEndpoint(System.getProperty("gcs.test.endpoint"));
        config.setAnonymous(true);
        config.setSigningCredentialsJson(System.getProperty("gcs.test.signing-key"));
        config.setBucket(bucket);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        return config;
    }
}
