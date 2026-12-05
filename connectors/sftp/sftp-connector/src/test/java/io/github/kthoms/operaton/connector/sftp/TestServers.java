/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

/** Server configurations for operaton.cfg.xml, built from the shared SFTP container. */
public final class TestServers {

    private TestServers() {}

    public static SftpServerConfig main() {
        SftpContainerSupport.ensureStarted();
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        return config;
    }

    public static SftpServerConfig pinnedWrong() {
        SftpServerConfig config = main();
        config.setHostKeyFingerprint(SftpContainerSupport.foreignFingerprint());
        return config;
    }
}
