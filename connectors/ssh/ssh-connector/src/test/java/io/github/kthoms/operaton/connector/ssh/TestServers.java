/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

/** Server configurations for operaton.cfg.xml, built from the shared OpenSSH container. */
public final class TestServers {

    private TestServers() {}

    public static SshServerConfig main() {
        SshContainerSupport.ensureStarted();
        return SshContainerSupport.demo();
    }

    public static SshServerConfig pinnedWrong() {
        SshServerConfig config = main();
        config.setHostKeyFingerprint(SshContainerSupport.foreignFingerprint());
        return config;
    }

    public static SshServerConfig wrongPassword() {
        SshServerConfig config = main();
        config.setPassword("not-the-password");
        return config;
    }

    public static SshServerConfig tinyOutput() {
        SshServerConfig config = main();
        config.setMaxOutputBytes(50);
        return config;
    }
}
