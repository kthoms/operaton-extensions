/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

/** Server configurations for operaton.cfg.xml, built from the shared Samba container. */
public final class TestServers {

    private TestServers() {}

    public static SmbServerConfig main() {
        SmbContainerSupport.ensureStarted();
        SmbServerConfig config = SmbContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        return config;
    }

    public static SmbServerConfig wrongPassword() {
        SmbServerConfig config = main();
        config.setPassword("not-the-password");
        return config;
    }
}
