/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

/** Server configurations for operaton.cfg.xml, built from the shared embedded servers. */
public final class TestServers {

    private TestServers() {}

    public static FtpServerConfig main() {
        FtpTestSupport.ensureStarted();
        return FtpTestSupport.demo();
    }

    /** An FTPS server whose self-signed certificate nothing trusts: the default trust store applies. */
    public static FtpServerConfig untrusted() {
        return FtpTestSupport.untrustedTls();
    }
}
